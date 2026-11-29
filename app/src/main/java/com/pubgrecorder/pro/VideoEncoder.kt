package com.pubgrecorder.pro

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.view.Surface
import java.nio.ByteBuffer

/** مشفّر H.264 يعتمد على Surface (أقل استهلاكاً للـ CPU) ويعمل على خيط مستقل. */
class VideoEncoder(private val cfg: RecConfig, private val l: Listener) {
    interface Listener {
        fun onFormat(format: MediaFormat)
        fun onSample(buffer: ByteBuffer, info: MediaCodec.BufferInfo)
        fun onError(msg: String)
    }

    private var codec: MediaCodec? = null
    var surface: Surface? = null
        private set
    @Volatile private var abort = false
    private var thread: Thread? = null

    private fun format(fancy: Boolean): MediaFormat {
        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, cfg.width, cfg.height)
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        f.setInteger(MediaFormat.KEY_BIT_RATE, cfg.bitrate)
        f.setInteger(MediaFormat.KEY_FRAME_RATE, cfg.fps)
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        if (fancy) {
            f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 2_000_000L / cfg.fps)
        }
        return f
    }

    fun prepare() {
        var last: Exception? = null
        for (fancy in listOf(true, false)) {
            var c: MediaCodec? = null
            try {
                c = MediaCodec.createByCodecName(cfg.encoderName)
                c.configure(format(fancy), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                surface = c.createInputSurface()
                codec = c
                return
            } catch (e: Exception) {
                last = e
                try { c?.release() } catch (_: Exception) {}
            }
        }
        throw IllegalStateException("فشل تهيئة مشفّر الفيديو: ${last?.message}")
    }

    fun start() {
        codec!!.start()
        thread = Thread({ loop() }, "VideoEncoder").also { it.start() }
    }

    fun requestKeyFrame() {
        try {
            codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (_: Exception) {}
    }

    private fun loop() {
        val c = codec ?: return
        val info = MediaCodec.BufferInfo()
        try {
            while (!abort) {
                val i = c.dequeueOutputBuffer(info, 10_000)
                when {
                    i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> l.onFormat(c.outputFormat)
                    i >= 0 -> {
                        val buf = c.getOutputBuffer(i)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (buf != null && info.size > 0) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            l.onSample(buf, info)
                        }
                        c.releaseOutputBuffer(i, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } catch (e: Exception) {
            if (!abort) l.onError("خطأ في ترميز الفيديو: ${e.message}")
        }
    }

    fun stop() {
        try { codec?.signalEndOfInputStream() } catch (_: Exception) {}
        thread?.join(3000)
        if (thread?.isAlive == true) { abort = true; thread?.join(1000) }
        try { codec?.stop() } catch (_: Exception) {}
        try { codec?.release() } catch (_: Exception) {}
        try { surface?.release() } catch (_: Exception) {}
        codec = null
    }
}
