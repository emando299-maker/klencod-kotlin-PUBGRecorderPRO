package com.pubgrecorder.pro

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.abs

class FloatingControllerService : Service() {
    private lateinit var wm: WindowManager
    private var root: View? = null
    private lateinit var lp: WindowManager.LayoutParams
    private val main = Handler(Looper.getMainLooper())
    private lateinit var panel: View
    private lateinit var mini: View
    private lateinit var dot: View
    private lateinit var timer: TextView
    private lateinit var btnRec: TextView
    private lateinit var btnPause: TextView

    private val stateListener: (Int) -> Unit = { refresh() }
    private val tick = object : Runnable {
        override fun run() {
            timer.text = formatDuration(RecorderState.elapsed())
            main.postDelayed(this, 500)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("InlinedApi", "ClickableViewAccessibility")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("float", "النافذة العائمة", NotificationManager.IMPORTANCE_MIN))
        val n = Notification.Builder(this, "float").setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("PUBG Recorder PRO").setContentText("أزرار التحكم العائمة نشطة").build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(102, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(102, n)

        if (!Settings.canDrawOverlays(this)) { stopSelf(); return START_NOT_STICKY }
        if (root != null) return START_NOT_STICKY

        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val v = LayoutInflater.from(this).inflate(R.layout.floating_controller, null)
        root = v
        panel = v.findViewById(R.id.panel)
        mini = v.findViewById(R.id.mini)
        dot = v.findViewById(R.id.dot)
        timer = v.findViewById(R.id.timer)
        btnRec = v.findViewById(R.id.btnRec)
        btnPause = v.findViewById(R.id.btnPause)

        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.LEFT; x = 40; y = 160 }

        btnRec.setOnClickListener {
            if (RecorderState.state == RecorderState.IDLE) {
                startActivity(
                    Intent(this, CaptureRequestActivity::class.java)
                        .putExtra(CaptureRequestActivity.EXTRA_GO_HOME, false)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } else sendToRecorder(RecordingService.ACTION_STOP)
        }
        btnPause.setOnClickListener { sendToRecorder(RecordingService.ACTION_TOGGLE_PAUSE) }
        v.findViewById<View>(R.id.btnHide).setOnClickListener { panel.visibility = View.GONE; mini.visibility = View.VISIBLE }

        val drag = View.OnTouchListener(object : View.OnTouchListener {
            var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
            override fun onTouch(view: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - sx; val dy = e.rawY - sy
                        if (abs(dx) > 10 || abs(dy) > 10) moved = true
                        if (moved) { lp.x = ox + dx.toInt(); lp.y = oy + dy.toInt(); wm.updateViewLayout(root, lp) }
                    }
                    MotionEvent.ACTION_UP -> if (!moved && view === mini) { mini.visibility = View.GONE; panel.visibility = View.VISIBLE }
                }
                return true
            }
        })
        panel.setOnTouchListener(drag)
        mini.setOnTouchListener(drag)

        wm.addView(v, lp)
        RecorderState.add(stateListener)
        refresh()
        main.post(tick)
        return START_NOT_STICKY
    }

    private fun sendToRecorder(action: String) {
        try { startService(Intent(this, RecordingService::class.java).setAction(action)) } catch (_: Exception) {}
    }

    private fun refresh() {
        val s = RecorderState.state
        btnRec.text = if (s == RecorderState.IDLE) "●" else "■"
        btnPause.visibility = if (s == RecorderState.IDLE) View.GONE else View.VISIBLE
        btnPause.text = if (s == RecorderState.PAUSED) "▶" else "❚❚"
        dot.setBackgroundResource(
            when (s) { RecorderState.RECORDING -> R.drawable.dot_rec; RecorderState.PAUSED -> R.drawable.dot_pause; else -> R.drawable.dot_idle }
        )
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        RecorderState.remove(stateListener)
        root?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        root = null
        super.onDestroy()
    }
}
