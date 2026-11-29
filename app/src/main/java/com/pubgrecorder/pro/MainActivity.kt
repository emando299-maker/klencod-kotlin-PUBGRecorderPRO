package com.pubgrecorder.pro

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var s: AppSettings
    private lateinit var tvStatus: TextView
    private lateinit var tvAuto: TextView
    private lateinit var swAuto: Switch
    private lateinit var swFloat: Switch
    private lateinit var spRes: Spinner
    private lateinit var spFps: Spinner
    private lateinit var spMbps: Spinner
    private lateinit var spAudio: Spinner
    private lateinit var spOrient: Spinner
    private lateinit var btnRecord: Button

    private val audioModes = listOf(1, 2, 3, 0)
    private val audioLabels = listOf("صوت اللعبة فقط", "الميكروفون فقط", "صوت اللعبة والميكروفون", "بدون صوت")
    private var resList = listOf<Int>()
    private var fpsList = listOf<Int>()
    private var mbpsList = listOf<Int>()

    private val stateListener: (Int) -> Unit = { updateButton() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        s = AppSettings(this)
        tvStatus = findViewById(R.id.tvStatus)
        tvAuto = findViewById(R.id.tvAuto)
        swAuto = findViewById(R.id.swAuto)
        swFloat = findViewById(R.id.swFloat)
        spRes = findViewById(R.id.spRes)
        spFps = findViewById(R.id.spFps)
        spMbps = findViewById(R.id.spMbps)
        spAudio = findViewById(R.id.spAudio)
        spOrient = findViewById(R.id.spOrient)
        btnRecord = findViewById(R.id.btnRecord)

        tvStatus.text = if (Capabilities.encoderName == null) "⚠ لا يوجد مشفّر H.264 على الجهاز"
        else "المشفّر: ${Capabilities.encoderName} (${if (Capabilities.isHardware) "عتادي ✔" else "برمجي"})\nالجهاز: ${Build.MANUFACTURER} ${Build.MODEL} — Android ${Build.VERSION.RELEASE}"

        spAudio.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, audioLabels)
        spAudio.setSelection(audioModes.indexOf(s.audioMode).coerceAtLeast(0))
        spAudio.onItemSelectedListener = sel { s.audioMode = audioModes[it] }

        spOrient.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("أفقي (مناسب للعب)", "عمودي"))
        spOrient.setSelection(if (s.landscape) 0 else 1)
        spOrient.onItemSelectedListener = sel { val l = it == 0; if (l != s.landscape) { s.landscape = l; fillRes() } }

        spRes.onItemSelectedListener = sel { if (resList.isNotEmpty()) { s.res = resList[it]; fillFps() } }
        spFps.onItemSelectedListener = sel { if (fpsList.isNotEmpty()) s.fps = fpsList[it] }
        spMbps.onItemSelectedListener = sel { if (mbpsList.isNotEmpty()) s.mbps = mbpsList[it] }

        swAuto.isChecked = s.auto
        swAuto.setOnCheckedChangeListener { _, c -> s.auto = c; applyAuto() }

        swFloat.isChecked = s.floating
        swFloat.setOnCheckedChangeListener { _, c ->
            s.floating = c
            if (c) ensureFloating() else stopService(Intent(this, FloatingControllerService::class.java))
        }

        btnRecord.setOnClickListener { onRecordClicked() }
        findViewById<Button>(R.id.btnGallery).setOnClickListener { startActivity(Intent(this, GalleryActivity::class.java)) }

        fillRes()
        applyAuto()
    }

    private fun sel(f: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = f(pos)
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }

    private fun fillRes() {
        resList = Capabilities.supportedResolutions(this, s.landscape)
        spRes.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, resList.map { "${it}p" })
        if (resList.isNotEmpty()) spRes.setSelection(resList.indexOf(resList.filter { it <= s.res }.maxOrNull() ?: resList.first()))
        fillFps()
        mbpsList = Capabilities.supportedBitrates()
        spMbps.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, mbpsList.map { "$it Mbps" })
        if (mbpsList.isNotEmpty()) spMbps.setSelection(mbpsList.indexOf(mbpsList.filter { it <= s.mbps }.maxOrNull() ?: mbpsList.first()))
        applyAuto()
    }

    private fun fillFps() {
        val res = resList.filter { it <= s.res }.maxOrNull() ?: resList.firstOrNull() ?: 720
        fpsList = Capabilities.supportedFps(this, res, s.landscape)
        spFps.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, fpsList.map { "$it FPS" })
        if (fpsList.isNotEmpty()) spFps.setSelection(fpsList.indexOf(if (s.fps in fpsList) s.fps else if (30 in fpsList) 30 else fpsList.first()))
    }

    private fun applyAuto() {
        val manual = !s.auto
        spRes.isEnabled = manual; spFps.isEnabled = manual; spMbps.isEnabled = manual
        val c = Capabilities.resolve(this, s)
        tvAuto.visibility = if (s.auto) View.VISIBLE else View.GONE
        tvAuto.text = if (c == null) "تعذّر اختيار إعدادات مناسبة"
        else "تلقائي: ${c.width}x${c.height} • ${c.fps} FPS • ${c.bitrate / 1_000_000} Mbps"
    }

    private fun onRecordClicked() {
        if (RecorderState.state != RecorderState.IDLE) {
            startService(Intent(this, RecordingService::class.java).setAction(RecordingService.ACTION_STOP))
            return
        }
        if (Capabilities.resolve(this, s) == null) { toast("لا توجد إعدادات فيديو مدعومة على هذا الجهاز"); return }
        if (!ensurePermissions()) return
        if (s.floating) ensureFloating()
        startActivity(Intent(this, CaptureRequestActivity::class.java).putExtra(CaptureRequestActivity.EXTRA_GO_HOME, true))
    }

    private fun ensurePermissions(): Boolean {
        val need = mutableListOf<String>()
        if (s.audioMode != 0 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.POST_NOTIFICATIONS
        if (need.isNotEmpty()) { requestPermissions(need.toTypedArray(), 10); return false }
        if (s.floating && !Settings.canDrawOverlays(this)) {
            toast("امنح إذن العرض فوق التطبيقات ثم اضغط تسجيل مجدداً")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return false
        }
        return true
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val i = permissions.indexOf(Manifest.permission.RECORD_AUDIO)
        if (i >= 0 && grantResults[i] != PackageManager.PERMISSION_GRANTED) {
            s.audioMode = 0
            spAudio.setSelection(audioModes.indexOf(0))
            toast("لم يُمنح إذن الصوت — سيتم التسجيل بدون صوت")
        }
        onRecordClicked()
    }

    private fun ensureFloating() {
        if (!Settings.canDrawOverlays(this)) {
            toast("امنح إذن العرض فوق التطبيقات لتفعيل الأزرار العائمة")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        startForegroundService(Intent(this, FloatingControllerService::class.java))
    }

    private fun updateButton() {
        btnRecord.text = if (RecorderState.state == RecorderState.IDLE) "● بدء التسجيل" else "■ إيقاف التسجيل"
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    override fun onResume() {
        super.onResume()
        RecorderState.add(stateListener)
        updateButton()
        if (s.floating && Settings.canDrawOverlays(this)) {
            try { startForegroundService(Intent(this, FloatingControllerService::class.java)) } catch (_: Exception) {}
        }
    }

    override fun onPause() {
        RecorderState.remove(stateListener)
        super.onPause()
    }
}