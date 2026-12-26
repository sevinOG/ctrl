package dev.sevin.ctrl.ui

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import dev.sevin.ctrl.service.CtrlForegroundService

class ScreenCaptureActivity : AppCompatActivity() {
    private val launcher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val intent = Intent(this, CtrlForegroundService::class.java)
                .setAction(CtrlForegroundService.ACTION_CAPTURE)
                .putExtra(CtrlForegroundService.EXTRA_CODE, result.resultCode)
                .putExtra(CtrlForegroundService.EXTRA_DATA, result.data)
            ContextCompat.startForegroundService(this, intent)
        }
        setResult(result.resultCode)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        launcher.launch(mgr.createScreenCaptureIntent())
    }
}
