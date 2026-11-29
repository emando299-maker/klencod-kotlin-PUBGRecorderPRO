package com.pubgrecorder.pro

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioAttributes
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max

/**
 * تسجيل صوت اللعبة (AudioPlaybackCapture) و/أو الميكروفون، دمجهما، وترميزهما AAC.
 * صيغة الصوت: 44.1kHz أحادي 16-bit.
 */
class AudioRecorder(
    projection: MediaProjection,
    mode: Int,
    private val l: Listener
) {
    interface Listener {
        fun onFormat(f: MediaFormat)
        fun onSample(b: ByteBuffer, i: MediaCodec.BufferInfo)
        fun isPaused(): Boolean
        fun onError(msg: String)
        fun onWarning(msg: String)
    }

    companion object { const val RATE = 44100 }

    private var game: AudioRecord? = null
    private var mic: AudioRecord? = null
    private var codec: MediaCodec? = null
    private var thread: Thread? = null
    @Volatile private var stopFlag = false
    private var baseUs = 0L

    @SuppressLint("MissingPermission")
    private fun buildGame(p: MediaProjection, buf: Int): AudioRecord {
        val cfg = AudioPlaybackCaptureConfiguration.Builder(p)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        return AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(cfg)
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
            )
            .setBufferSizeInBytes(buf).build()
    }

    @SuppressLint("MissingPermission")
    private fun buildMic(buf: Int): AudioRecord =
        AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buf)

    init {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val buf = max(min, 4096) * 4
        if (mode and 1 != 0) {
            try {
                val r = buildGame(projection, buf)
                if (r.state == AudioRecord.STATE_INITIALIZED) game = r else r.release()
            } catch (e: Exception) { /* يُعالج أدناه */ }
            if (game == null) l.onWarning("تعذّر التقاط صوت اللعبة على هذا الجهاز.")
        }
        if (mode and 2 != 0) {
            try {
                val r = buildMic(buf)
                if (r.state == AudioRecord.STATE_INITIALIZED) mic = r else r.release()
            } catch (e: Exception) { }
            if (mic == null) l.onWarning("تعذّر فتح الميكروفون.")
        }
        if (game == null && mic == null) throw IllegalStateException("لا يوجد أي مصدر صوت متاح")
    }

    fun start(baseUs: Long) {
        this.baseUs = baseUs
        val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1)
        f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        f.setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        c.start()
        codec = c
        try {
            game?.startRecording()
            mic?.startRecording()
        } catch (e: Exception) {
            release()
            throw e
        }
        thread = Thread({ loop() }, "AudioRecorder").also { it.start() }
    }

    private fun readFull(r: AudioRecord, buf: ShortArray): Int {
        var off = 0
        while (off < buf.size && !stopFlag) {
            val n = r.read(buf, off, buf.size - off, AudioRecord.READ_BLOCKING)
            if (n < 0) return n
            off += n
        }
        return off
    }

    private fun loop() {
        val c = codec ?: return
        val info = MediaCodec.BufferInfo()
        val chunk = 1024
        val chunkUs = chunk * 1_000_000L / RATE
        val a = ShortArray(chunk)
        val b = ShortArray(chunk)
        val out = ByteArray(chunk * 2)
        var fed = 0L
        var t0 = -1L
        var sawSound = false
        var activeChunks = 0
        var warned = false
        try {
            while (!stopFlag) {
                var err = 0
                game?.let { val n = readFull(it, a); if (n < 0) err = n }
                mic?.let { val n = readFull(it, b); if (n < 0) err = n }
                if (err < 0) { l.onError("انقطع التقاط الصوت (رمز $err). سيستمر الفيديو بدون صوت."); break }
                if (stopFlag) break
                if (!l.isPaused()) {
                    if (t0 < 0) t0 = max(0L, (System.nanoTime() / 1000 - baseUs) - chunkUs)
                    var peak = 0
                    for (i in 0 until chunk) {
                        var s = 0
                        if (game != null) { s += a[i]; peak = max(peak, abs(a[i].toInt())) }
                        if (mic != null) s += b[i]
                        s = s.coerceIn(-32768, 32767)
                        out[2 * i] = (s and 0xff).toByte()
                        out[2 * i + 1] = ((s shr 8) and 0xff).toByte()
                    }
                    if (peak > 0) sawSound = true
                    activeChunks++
                    if (game != null && !sawSound && !warned && activeChunks * chunkUs >= 8_000_000L) {
                        warned = true
                        l.onWarning("لم يُلتقط أي صوت من اللعبة بعد 8 ثوانٍ. قد تكون اللعبة تمنع التقاط الصوت الداخلي أو أنها صامتة.")
                    }
                    val idx = c.dequeueInputBuffer(10_000)
                    if (idx >= 0) {
                        val ib = c.getInputBuffer(idx)!!
                        ib.clear(); ib.put(out, 0, chunk * 2)
                        c.queueInputBuffer(idx, 0, chunk * 2, t0 + fed * 1_000_000L / RATE, 0)
                        fed += chunk
                    }
                }
                drain(c, info, 0)
            }
            // EOS
            val idx = c.dequeueInputBuffer(100_000)
            if (idx >= 0) {
                val pts = (if (t0 < 0) 0 else t0) + fed * 1_000_000L / RATE
                c.queueInputBuffer(idx, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                var tries = 0
                while (tries++ < 100 && !drain(c, info, 10_000)) { /* انتظار EOS */ }
            }
        } catch (e: Exception) {
            l.onError("خطأ في ترميز الصوت: ${e.message}")
        } finally {
            release()
        }
    }

    /** يُرجع true عند وصول EOS. */
    private fun drain(c: MediaCodec, info: MediaCodec.BufferInfo, timeoutUs: Long): Boolean {
        while (true) {
            val i = c.dequeueOutputBuffer(info, timeoutUs)
            when {
                i == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> l.onFormat(c.outputFormat)
                i >= 0 -> {
                    val ob = c.getOutputBuffer(i)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        l.onSample(ob, info)
                    }
                    c.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
                }
            }
        }
    }

    private fun release() {
        try { game?.stop() } catch (_: Exception) {}
        try { mic?.stop() } catch (_: Exception) {}
        try { game?.release() } catch (_: Exception) {}
        try { mic?.release() } catch (_: Exception) {}
        try { codec?.stop() } catch (_: Exception) {}
        try { codec?.release() } catch (_: Exception) {}
        game = null; mic = null; codec = null
    }

    fun stop() {
        stopFlag = true
        thread?.join(4000)
    }
}
