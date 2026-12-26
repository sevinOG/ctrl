package dev.sevin.ctrl.ui

import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import dev.sevin.ctrl.CtrlApp
import dev.sevin.ctrl.R
import dev.sevin.ctrl.download.ModelDownloader
import dev.sevin.ctrl.models.CatalogModel
import dev.sevin.ctrl.models.ModelCatalog
import java.io.File
import kotlin.concurrent.thread

class ModelDownloadActivity : AppCompatActivity() {
    private lateinit var downloader: ModelDownloader

    private val importModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "imported.gguf"
        val dest = File(downloader.modelDir(), name.ifBlank { "imported.gguf" })
        thread {
            contentResolver.openInputStream(uri).use { input ->
                dest.outputStream().use { output -> input!!.copyTo(output) }
            }
            runOnUiThread {
                CtrlApp.instance.runtime.settings.ggufUri = dest.absolutePath
                render()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_models)
        WindowInsetsHelper.edgeToEdge(
            this,
            findViewById(R.id.modelsRoot),
            top = findViewById(R.id.toolbar),
        )
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        downloader = ModelDownloader(this)
        render()
    }

    private fun render() {
        val list = findViewById<LinearLayout>(R.id.modelList)
        list.removeAllViews()
        ModelCatalog.recommended.forEach { model ->
            list.addView(card(model))
        }
        val importBtn = MaterialButton(this).apply {
            text = "Import GGUF or LiteRT model"
            setOnClickListener { importModel.launch(arrayOf("*/*")) }
        }
        list.addView(importBtn)
        val current = TextView(this).apply {
            val path = CtrlApp.instance.runtime.settings.ggufUri.ifBlank { "none" }
            text = "Selected: $path"
            setTextColor(getColor(R.color.ctrl_muted))
            setPadding(0, 24, 0, 0)
        }
        list.addView(current)
    }

    private fun card(model: CatalogModel): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_section)
            setPadding(24, 24, 24, 24)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            lp.bottomMargin = 16
            layoutParams = lp
        }
        box.addView(TextView(this).apply {
            text = model.title
            setTextColor(getColor(R.color.ctrl_text))
            textSize = 16f
        })
        box.addView(TextView(this).apply {
            text = model.subtitle + if (model.gated) " · license on Hugging Face" else ""
            setTextColor(getColor(R.color.ctrl_muted))
        })
        val status = TextView(this).apply {
            text = if (downloader.isInstalled(model)) "Installed" else "Not installed"
            setTextColor(getColor(R.color.ctrl_muted))
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = if (downloader.isInstalled(model)) 100 else 0
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val download = MaterialButton(this).apply {
            text = if (downloader.isInstalled(model)) "Use" else "Download"
            setOnClickListener {
                if (downloader.isInstalled(model)) {
                    CtrlApp.instance.runtime.settings.ggufUri = downloader.installedFile(model).absolutePath
                    render()
                    return@setOnClickListener
                }
                isEnabled = false
                thread {
                    val result = downloader.download(model) { state ->
                        runOnUiThread {
                            status.text = state.message
                            if (state.total > 0) bar.progress = ((state.bytes * 100) / state.total).toInt()
                        }
                    }
                    runOnUiThread {
                        status.text = result.message
                        isEnabled = true
                        if (result.ok) {
                            CtrlApp.instance.runtime.settings.ggufUri = result.path
                            render()
                        }
                    }
                }
            }
        }
        row.addView(download)
        box.addView(status)
        box.addView(bar)
        box.addView(row)
        return box
    }
}
