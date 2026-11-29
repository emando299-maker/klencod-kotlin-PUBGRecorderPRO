package com.pubgrecorder.pro

import android.content.ContentValues
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** ينسّق: VirtualDisplay → VideoEncoder + AudioRecorder → MediaMuxer → MediaStore (Movies/PUBG Recorder PRO). */
class ScreenRecorder(
    private val ctx: Context,
    private val projection: MediaProjection,
    private val cfg: RecConfig,
    private val cb: Callback
) {
    interface Callback {
        fun onFatal(msg: String)
        fun onWarning(msg: String)
    }

    private val lock = Any()
    private var uri: Uri? = null
    private var pfd: ParcelFileDescriptor? = null
    private var muxer: MediaMuxer? = null
    private var videoEnc: VideoEncoder? = null
    private var audio: AudioRecorder? = null
    private var display: VirtualDisplay? = null
    private var videoTrack = -1
    private var audioTrack = -1
    private var expectAudio = false
    private var muxerStarted = false
    @Volatile private var paused = false
    private var waitKey = true
    private var baseUs = 0L
    private var pausedTotalUs = 0L
    private var pauseStartUs = 0L
    private var lastVideoPts = -1L
    private var lastAudioPts = -1L
    private var samples = 0
    private var stopped = false

    private fun nowUs() = System.nanoTime() / 1000

    fun elapsedMs(): Long {
        synchronized(lock) {
            val end = if (paused) pauseStartUs else nowUs()
            return maxOf(0L, (end - baseUs - pausedTotalUs) / 1000)
        }
    }

    private val videoListener = object : VideoEncoder.Listener {
        override fun onFormat(format: MediaFormat) {
            synchronized(lock) {
                if (stopped || videoTrack >= 0) return
                videoTrack = muxer!!.addTrack(format)
                tryStartMuxer()
            }
        }
        override fun onSample(buffer: ByteBuffer, info: MediaCodec.BufferInfo) = writeVideo(buffer, info)
        override fun onError(msg: String) = cb.onFatal(msg)
    }

    private val audioListener = object : AudioRecorder.Listener {
        override fun onFormat(f: MediaFormat) {
            synchronized(lock) {
                if (stopped || audioTrack >= 0) return
                audioTrack = muxer!!.addTrack(f)
                tryStartMuxer()
            }
        }
        override fun onSample(b: ByteBuffer, i: MediaCodec.BufferInfo) = writeAudio(b, i)
        override fun isPaused() = paused
        override fun onError(msg: String) {
            synchronized(lock) {
                if (audioTrack < 0) { expectAudio = false; tryStartMuxer() }
            }
            cb.onWarning(msg)
        }
        override fun onWarning(msg: String) = cb.onWarning(msg)
    }

    private fun tryStartMuxer() {
        if (!muxerStarted && !stopped && videoTrack >= 0 && (!expectAudio || audioTrack >= 0)) {
            muxer!!.start()
            muxerStarted = true
            waitKey = true
            videoEnc?.requestKeyFrame()
        }
    }

    private fun writeVideo(buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            if (!muxerStarted || stopped || paused) return
            if (waitKey) {
                if (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) waitKey = false else return
            }
            var pts = info.presentationTimeUs - baseUs - pausedTotalUs
            if (pts < 0) pts = 0
            if (pts <= lastVideoPts) pts = lastVideoPts + 1
            lastVideoPts = pts
            info.presentationTimeUs = pts
            try { muxer!!.writeSampleData(videoTrack, buf, info); samples++ }
            catch (e: Exception) { cb.onFatal("خطأ في كتابة الفيديو: ${e.message}") }
        }
    }

    private fun writeAudio(buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            if (!muxerStarted || stopped || paused || audioTrack < 0) return
            var pts = info.presentationTimeUs
            if (pts <= lastAudioPts) pts = lastAudioPts + 1
            lastAudioPts = pts
            info.presentationTimeUs = pts
            try { muxer!!.writeSampleData(audioTrack, buf, info) } catch (_: Exception) {}
        }
    }

    fun start() {
        val resolver = ctx.contentResolver
        val name = "PUBG_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
        val v = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/PUBG Recorder PRO")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v)
            ?: throw IllegalStateException("تعذّر إنشاء ملف الفيديو")
        try {
            pfd = resolver.openFileDescriptor(uri!!, "rw")
                ?: throw IllegalStateException("تعذّر فتح ملف الفيديو")
            muxer = MediaMuxer(pfd!!.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            if (cfg.audioMode != 0) {
                try { audio = AudioRecorder(projection, cfg.audioMode, audioListener); expectAudio = true }
                catch (e: Exception) { cb.onWarning("تعذّر تهيئة الصوت (${e.message}). سيتم التسجيل بدون صوت."); audio = null }
            }
            val enc = VideoEncoder(cfg, videoListener)
            enc.prepare()
            videoEnc = enc
            baseUs = nowUs()
            val dpi = ctx.resources.displayMetrics.densityDpi
            display = projection.createVirtualDisplay(
                "PUBGRecorder", cfg.width, cfg.height, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, enc.surface, null, null
            )
            audio?.let {
                try { it.start(baseUs) }
                catch (e: Exception) { cb.onWarning("تعذّر بدء الصوت (${e.message}). سيتم التسجيل بدون صوت."); audio = null; expectAudio = false }
            }
            enc.start()
        } catch (e: Exception) {
            abortAndDelete()
            throw e
        }
    }

    fun pause() {
        synchronized(lock) {
            if (!paused && muxerStarted) { paused = true; pauseStartUs = nowUs() }
        }
    }

    fun resume() {
        synchronized(lock) {
            if (paused) {
                pausedTotalUs += nowUs() - pauseStartUs
                paused = false
                waitKey = true
                videoEnc?.requestKeyFrame()
            }
        }
    }

    /** يوقف ويُغلق الملف بشكل سليم. يُرجع Uri أو null إذا لم يُحفظ شيء صالح. */
    fun stop(): Uri? {
        synchronized(lock) { if (stopped) return null }
        try { display?.release() } catch (_: Exception) {}
        display = null
        try { audio?.stop() } catch (_: Exception) {}
        try { videoEnc?.stop() } catch (_: Exception) {}
        var ok = false
        synchronized(lock) {
            stopped = true
            try {
                if (muxerStarted && samples > 0) { muxer?.stop(); ok = true }
            } catch (_: Exception) { ok = false }
            try { muxer?.release() } catch (_: Exception) {}
            try { pfd?.close() } catch (_: Exception) {}
        }
        val u = uri ?: return null
        return if (ok) {
            val v = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            try { ctx.contentResolver.update(u, v, null, null) } catch (_: Exception) {}
            u
        } else {
            try { ctx.contentResolver.delete(u, null, null) } catch (_: Exception) {}
            null
        }
    }

    private fun abortAndDelete() {
        try { display?.release() } catch (_: Exception) {}
        try { audio?.stop() } catch (_: Exception) {}
        try { videoEnc?.stop() } catch (_: Exception) {}
        try { muxer?.release() } catch (_: Exception) {}
        try { pfd?.close() } catch (_: Exception) {}
        uri?.let { try { ctx.contentResolver.delete(it, null, null) } catch (_: Exception) {} }
        stopped = true
    }
}
