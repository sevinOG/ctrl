package dev.sevin.ctrl.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.checkbox.MaterialCheckBox
import dev.sevin.ctrl.CtrlApp
import dev.sevin.ctrl.R

class DisclosureActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (CtrlApp.instance.runtime.settings.disclosureAccepted) {
            goNext()
            return
        }
        setContentView(R.layout.activity_disclosure)
        WindowInsetsHelper.edgeToEdge(this, findViewById(R.id.disclosureRoot))
        val check = findViewById<MaterialCheckBox>(R.id.consentCheck)
        val button = findViewById<Button>(R.id.btnConsent)
        check.setOnCheckedChangeListener { _, checked -> button.isEnabled = checked }
        button.setOnClickListener {
            if (!check.isChecked) return@setOnClickListener
            CtrlApp.instance.runtime.settings.disclosureAccepted = true
            goNext()
        }
    }

    private fun goNext() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
