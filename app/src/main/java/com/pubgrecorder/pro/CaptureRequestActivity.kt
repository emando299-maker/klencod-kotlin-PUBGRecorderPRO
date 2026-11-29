package com.pubgrecorder.pro

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Toast

/** شفافة: تطلب إذن MediaProjection ثم تشغّل RecordingService. */
class CaptureRequestActivity : Activity() {
    companion object { const val EXTRA_GO_HOME = "home" }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (RecorderState.state != RecorderState.IDLE) { finish(); return }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(mpm.createScreenCaptureIntent(), 1)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK && data != null) {
            startForegroundService(
                Intent(this, RecordingService::class.java)
                    .setAction(RecordingService.ACTION_START)
                    .putExtra(RecordingService.EXTRA_CODE, resultCode)
                    .putExtra(RecordingService.EXTRA_DATA, data)
            )
            if (intent.getBooleanExtra(EXTRA_GO_HOME, true)) {
                startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        } else {
            Toast.makeText(this, "تم رفض إذن تسجيل الشاشة", Toast.LENGTH_LONG).show()
        }
        finish()
    }
}
