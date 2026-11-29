package com.pubgrecorder.pro

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast

class RecordingService : Service() {
    companion object {
        const val ACTION_START = "com.pubgrecorder.pro.START"
        const val ACTION_STOP = "com.pubgrecorder.pro.STOP"
        const val ACTION_TOGGLE_PAUSE = "com.pubgrecorder.pro.TOGGLE_PAUSE"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val CH = "recording"
        private const val NID = 101
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var ctrlThread: HandlerThread
    private lateinit var ctrl: Handler
    private var projection: MediaProjection? = null
    private var recorder: ScreenRecorder? = null
    @Volatile private var stopping = false
    private var lastThermal = 0

    private val projCb = object : MediaProjection.Callback() {
        override fun onStop() { ctrl.post { stopRecording("أوقف النظام تسجيل الشاشة") } }
    }

    private val thermalListener = PowerManager.OnThermalStatusChangedListener { st ->
        if (st >= PowerManager.THERMAL_STATUS_CRITICAL) {
            ctrl.post { stopRecording("الجهاز ساخن جداً — تم إيقاف التسجيل وحفظه") }
        } else if (st >= PowerManager.THERMAL_STATUS_SEVERE && lastThermal < PowerManager.THERMAL_STATUS_SEVERE) {
            toast("تحذير: حرارة الجهاز مرتفعة. فكّر بخفض الجودة أو إيقاف التسجيل.")
        }
        lastThermal = st
    }

    override fun onCreate() {
        super.onCreate()
        ctrlThread = HandlerThread("RecCtrl").also { it.start() }
        ctrl = Handler(ctrlThread.looper)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "التسجيل", NotificationManager.IMPORTANCE_LOW))
        try {
            getSystemService(PowerManager::class.java).addThermalStatusListener(mainExecutor, thermalListener)
        } catch (_: Exception) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> ctrl.post { stopRecording(null) }
            ACTION_TOGGLE_PAUSE -> ctrl.post { togglePause() }
        }
        return START_NOT_STICKY
    }

    private fun toast(m: String) = main.post { Toast.makeText(applicationContext, m, Toast.LENGTH_LONG).show() }

    @SuppressLint("InlinedApi")
    private fun handleStart(i: Intent) {
        val settings = AppSettings(this)
        var cfg = Capabilities.resolve(this, settings)
        val micGranted = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (cfg != null && cfg.audioMode != 0 && !micGranted) {
            cfg = cfg.copy(audioMode = 0)
            toast("إذن الصوت غير ممنوح — سيتم التسجيل بدون صوت.")
        }
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (Build.VERSION.SDK_INT >= 30 && cfg != null && cfg.audioMode and 2 != 0) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        startForeground(NID, buildNotification(false), type)

        if (RecorderState.state != RecorderState.IDLE) return
        if (cfg == null) { failStart("لا يوجد مشفّر H.264 مناسب على هذا الجهاز"); return }
        val code = i.getIntExtra(EXTRA_CODE, 0)
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(EXTRA_DATA, Intent::class.java) else i.getParcelableExtra(EXTRA_DATA)
        if (data == null) { failStart("لم يُمنح إذن تسجيل الشاشة"); return }
        stopping = false
        try {
            val mp = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
            mp.registerCallback(projCb, main)
            projection = mp
        } catch (e: Exception) { failStart("رفض النظام إذن التسجيل: ${e.message}"); return }

        val finalCfg = cfg
        ctrl.post {
            try {
                val r = ScreenRecorder(applicationContext, projection!!, finalCfg, object : ScreenRecorder.Callback {
                    override fun onFatal(msg: String) { ctrl.post { stopRecording(msg) } }
                    override fun onWarning(msg: String) { toast(msg) }
                })
                r.start()
                recorder = r
                RecorderState.elapsedProvider = { recorder?.elapsedMs() ?: 0L }
                RecorderState.update(RecorderState.RECORDING)
                main.post { notifyUpdate(false) }
                toast("بدأ التسجيل ${finalCfg.width}x${finalCfg.height} @${finalCfg.fps}fps")
            } catch (e: Exception) {
                failStart("فشل بدء التسجيل: ${e.message}")
            }
        }
    }

    private fun failStart(msg: String) {
        toast(msg)
        ctrl.post { releaseProjection() }
        RecorderState.update(RecorderState.IDLE)
        main.post { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    }

    private fun releaseProjection() {
        projection?.let {
            try { it.unregisterCallback(projCb) } catch (_: Exception) {}
            try { it.stop() } catch (_: Exception) {}
        }
        projection = null
    }

    private fun togglePause() {
        val r = recorder ?: return
        if (RecorderState.state == RecorderState.RECORDING) {
            r.pause(); RecorderState.update(RecorderState.PAUSED); main.post { notifyUpdate(true) }
        } else if (RecorderState.state == RecorderState.PAUSED) {
            r.resume(); RecorderState.update(RecorderState.RECORDING); main.post { notifyUpdate(false) }
        }
    }

    private fun stopRecording(reason: String?) {
        if (stopping) return
        stopping = true
        val r = recorder
        recorder = null
        var saved = false
        try { saved = r?.stop() != null } catch (_: Exception) {}
        releaseProjection()
        RecorderState.update(RecorderState.IDLE)
        if (saved) toast(if (reason != null) "$reason\nتم حفظ الفيديو." else "تم حفظ الفيديو في Movies/PUBG Recorder PRO")
        else if (reason != null) toast(reason)
        else if (r != null) toast("لم يُحفظ فيديو صالح.")
        main.post { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(paused: Boolean): Notification {
        fun svc(a: String, rc: Int) = PendingIntent.getService(
            this, rc, Intent(this, RecordingService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("PUBG Recorder PRO")
            .setContentText(if (paused) "التسجيل متوقف مؤقتاً" else "جارٍ تسجيل الشاشة…")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "إيقاف", svc(ACTION_STOP, 1)).build())
            .addAction(Notification.Action.Builder(null, if (paused) "استئناف" else "إيقاف مؤقت", svc(ACTION_TOGGLE_PAUSE, 2)).build())
        if (!paused) b.setUsesChronometer(true).setWhen(System.currentTimeMillis() - RecorderState.elapsed())
        return b.build()
    }

    private fun notifyUpdate(paused: Boolean) {
        getSystemService(NotificationManager::class.java).notify(NID, buildNotification(paused))
    }

    override fun onDestroy() {
        try { getSystemService(PowerManager::class.java).removeThermalStatusListener(thermalListener) } catch (_: Exception) {}
        val r = recorder
        if (r != null) { recorder = null; try { r.stop() } catch (_: Exception) {}; RecorderState.update(RecorderState.IDLE) }
        releaseProjection()
        ctrlThread.quitSafely()
        super.onDestroy()
    }
}
