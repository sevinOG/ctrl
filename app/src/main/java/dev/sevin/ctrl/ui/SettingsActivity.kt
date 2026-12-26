package dev.sevin.ctrl.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.SeekBar
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import dev.sevin.ctrl.CtrlApp
import dev.sevin.ctrl.R
import dev.sevin.ctrl.provider.ModelInfo
import dev.sevin.ctrl.provider.ProviderId
import dev.sevin.ctrl.provider.ProviderParsers
import dev.sevin.ctrl.safety.CrashReporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class SettingsActivity : AppCompatActivity() {
    private val settings get() = CtrlApp.instance.runtime.settings
    private var models: List<ModelInfo> = emptyList()

    private val pickGguf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            settings.ggufUri = uri.toString()
            findViewById<TextView>(R.id.ggufPath).text = uri.toString()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        WindowInsetsHelper.edgeToEdge(
            this,
            findViewById(R.id.settingsRoot),
            top = findViewById(R.id.toolbar),
            bottom = findViewById(R.id.settingsScroll),
        )
        findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar)
            .setNavigationOnClickListener { finish() }

        val spinner = findViewById<Spinner>(R.id.providerSpinner)
        spinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            ProviderId.entries.map { it.displayName },
        )
        spinner.setSelection(ProviderId.entries.indexOf(settings.selectedProvider))
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                settings.selectedProvider = ProviderId.entries[position]
                bindProvider()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        findViewById<View>(R.id.btnTest).setOnClickListener { testKey() }
        findViewById<View>(R.id.btnRefreshModels).setOnClickListener { refreshModels() }
        findViewById<View>(R.id.btnPickGguf).setOnClickListener {
            pickGguf.launch(arrayOf("*/*"))
        }
        findViewById<View>(R.id.btnModels).setOnClickListener {
            startActivity(android.content.Intent(this, ModelDownloadActivity::class.java))
        }
        val backendSpinner = findViewById<Spinner>(R.id.backendSpinner)
        backendSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("vulkan", "cpu"),
        )
        backendSpinner.setSelection(if (settings.localBackend == "cpu") 1 else 0)
        findViewById<View>(R.id.btnBenchmark).setOnClickListener { runBenchmark() }
        findViewById<SeekBar>(R.id.maxSteps).setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val steps = 10 + progress
                    findViewById<TextView>(R.id.maxStepsLabel).text = "Max agent steps: $steps"
                    if (fromUser) settings.maxSteps = steps
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            },
        )
        findViewById<SeekBar>(R.id.chatHeadSize).setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val size = 28 + progress
                    findViewById<TextView>(R.id.chatHeadSizeLabel).text = "Chat head size: ${size}dp"
                    if (fromUser) {
                        settings.chatHeadSizeDp = size
                        CtrlApp.instance.runtime.overlay.applyBubbleSize()
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            },
        )
        findViewById<View>(R.id.btnCopyDebug).setOnClickListener { copyDebugLog() }
        findViewById<View>(R.id.btnRunSetup).setOnClickListener {
            startActivity(
                android.content.Intent(this, OnboardingActivity::class.java)
                    .putExtra(OnboardingActivity.EXTRA_RERUN, true),
            )
        }
        findViewById<CheckBox>(R.id.autoApproveActions).setOnCheckedChangeListener { _, checked ->
            settings.autoApproveActions = checked
            findViewById<CheckBox>(R.id.autoApprovePayments).isEnabled = checked
            CtrlApp.instance.runtime.notifyChanged()
        }
        findViewById<View>(R.id.btnSave).setOnClickListener {
            save()
            finish()
        }
        bindProvider()
        restoreFields()
    }

    private fun bindProvider() {
        val provider = settings.selectedProvider
        findViewById<LinearLayout>(R.id.cloudBlock).visibility =
            if (provider == ProviderId.LOCAL) View.GONE else View.VISIBLE
        findViewById<LinearLayout>(R.id.waerBlock).visibility =
            if (provider == ProviderId.WAERHOUSE) View.VISIBLE else View.GONE
        findViewById<LinearLayout>(R.id.localBlock).visibility =
            if (provider == ProviderId.LOCAL) View.VISIBLE else View.GONE
        findViewById<EditText>(R.id.apiKey).visibility =
            if (provider == ProviderId.WAERHOUSE || provider == ProviderId.LOCAL) View.GONE else View.VISIBLE
        findViewById<EditText>(R.id.apiKey).setText(settings.apiKey(provider))
        findViewById<EditText>(R.id.manualModel).setText(settings.model(provider))
        loadCachedModels(provider)
        if (provider == ProviderId.LOCAL) {
            val stats = CtrlApp.instance.runtime.engines.llama.stats()
            findViewById<TextView>(R.id.engineStats).text =
                "Engine ${stats.backend}: loaded=${stats.loaded} rss=${stats.rssBytes} thermal=${stats.thermalStatus}"
        }
    }

    private fun restoreFields() {
        findViewById<EditText>(R.id.baseUrl).setText(settings.waerhouseUrl)
        findViewById<EditText>(R.id.waerKey).setText(settings.apiKey(ProviderId.WAERHOUSE))
        findViewById<TextView>(R.id.ggufPath).text =
            settings.ggufUri.ifBlank { "No GGUF selected" }
        findViewById<EditText>(R.id.ctxSize).setText(settings.contextSize.toString())
        findViewById<EditText>(R.id.threads).setText(settings.threads.toString())
        findViewById<EditText>(R.id.gpuLayers).setText(settings.gpuLayers.toString())
        findViewById<Spinner>(R.id.backendSpinner).setSelection(if (settings.localBackend == "cpu") 1 else 0)
        findViewById<CheckBox>(R.id.fallbackToLocal).isChecked = settings.fallbackToLocal
        findViewById<CheckBox>(R.id.screenshotsEnabled).isChecked = settings.screenshotsEnabled
        findViewById<CheckBox>(R.id.autoApproveActions).isChecked = settings.autoApproveActions
        findViewById<CheckBox>(R.id.autoApprovePayments).isChecked = settings.autoApprovePayments
        findViewById<CheckBox>(R.id.autoApprovePayments).isEnabled = settings.autoApproveActions
        findViewById<CheckBox>(R.id.keepScreenOn).isChecked = settings.keepScreenOnWhileWorking
        findViewById<CheckBox>(R.id.chatHeadEnabled).isChecked = settings.chatHeadVisible
        findViewById<SeekBar>(R.id.chatHeadSize).progress = settings.chatHeadSizeDp - 28
        findViewById<TextView>(R.id.chatHeadSizeLabel).text = "Chat head size: ${settings.chatHeadSizeDp}dp"
        findViewById<SeekBar>(R.id.maxSteps).progress = settings.maxSteps - 10
        findViewById<TextView>(R.id.maxStepsLabel).text = "Max agent steps: ${settings.maxSteps}"
        findViewById<EditText>(R.id.sparseThreshold).setText(settings.sparseThreshold.toString())
    }

    private fun save() {
        val provider = settings.selectedProvider
        if (provider != ProviderId.LOCAL && provider != ProviderId.WAERHOUSE) {
            settings.setApiKey(provider, findViewById<EditText>(R.id.apiKey).text.toString())
        }
        if (provider == ProviderId.WAERHOUSE) {
            settings.waerhouseUrl = findViewById<EditText>(R.id.baseUrl).text.toString()
            settings.setApiKey(ProviderId.WAERHOUSE, findViewById<EditText>(R.id.waerKey).text.toString())
        }
        val spinnerModel = findViewById<Spinner>(R.id.modelSpinner).selectedItem as? String
        val manual = findViewById<EditText>(R.id.manualModel).text.toString().trim()
        val model = manual.ifBlank { spinnerModel.orEmpty() }
        if (provider != ProviderId.LOCAL) settings.setModel(provider, model)
        settings.contextSize = findViewById<EditText>(R.id.ctxSize).text.toString().toIntOrNull() ?: 4096
        settings.threads = findViewById<EditText>(R.id.threads).text.toString().toIntOrNull() ?: 4
        settings.gpuLayers = findViewById<EditText>(R.id.gpuLayers).text.toString().toIntOrNull() ?: 99
        settings.localBackend = findViewById<Spinner>(R.id.backendSpinner).selectedItem as? String ?: "vulkan"
        settings.fallbackToLocal = findViewById<CheckBox>(R.id.fallbackToLocal).isChecked
        settings.screenshotsEnabled = findViewById<CheckBox>(R.id.screenshotsEnabled).isChecked
        settings.autoApproveActions = findViewById<CheckBox>(R.id.autoApproveActions).isChecked
        settings.autoApprovePayments = findViewById<CheckBox>(R.id.autoApprovePayments).isChecked
        settings.keepScreenOnWhileWorking = findViewById<CheckBox>(R.id.keepScreenOn).isChecked
        settings.chatHeadSizeDp = 28 + findViewById<SeekBar>(R.id.chatHeadSize).progress
        CtrlApp.instance.runtime.overlay.applyBubbleSize()
        settings.maxSteps = 10 + findViewById<SeekBar>(R.id.maxSteps).progress
        settings.sparseThreshold = findViewById<EditText>(R.id.sparseThreshold).text.toString().toIntOrNull() ?: 6
        applyChatHead(findViewById<CheckBox>(R.id.chatHeadEnabled).isChecked)
    }

    private fun applyChatHead(visible: Boolean) {
        val runtime = CtrlApp.instance.runtime
        if (visible) {
            if (!android.provider.Settings.canDrawOverlays(this)) {
                startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:$packageName"),
                    ),
                )
                return
            }
            runtime.settings.chatHeadVisible = true
            dev.sevin.ctrl.service.CtrlForegroundService.start(
                this,
                dev.sevin.ctrl.service.CtrlForegroundService.ACTION_SHOW_HEAD,
            )
        } else if (runtime.overlay.showing) {
            runtime.overlay.dismissFromUser()
        } else {
            runtime.settings.chatHeadVisible = false
        }
    }

    private fun currentDraft() = settings.currentConfig().copy(
        apiKey = when (settings.selectedProvider) {
            ProviderId.WAERHOUSE -> findViewById<EditText>(R.id.waerKey).text.toString()
            ProviderId.LOCAL -> ""
            else -> findViewById<EditText>(R.id.apiKey).text.toString()
        },
        baseUrl = findViewById<EditText>(R.id.baseUrl).text.toString(),
        model = findViewById<EditText>(R.id.manualModel).text.toString(),
        ggufUri = settings.ggufUri,
    )

    private fun testKey() {
        save()
        val resultView = findViewById<TextView>(R.id.testResult)
        resultView.text = "Testing…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                CtrlApp.instance.runtime.client.testKey(settings.currentConfig())
            }
            resultView.text = result.message
        }
    }

    private fun refreshModels() {
        save()
        val resultView = findViewById<TextView>(R.id.testResult)
        resultView.text = "Loading models…"
        lifecycleScope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    CtrlApp.instance.runtime.client.listModels(settings.currentConfig())
                }
                models = list
                cacheModels(settings.selectedProvider, list)
                bindModelSpinner(list)
                resultView.text = "Loaded ${list.size} models"
            } catch (e: Exception) {
                resultView.text = e.message
            }
        }
    }

    private fun loadCachedModels(provider: ProviderId) {
        val raw = settings.cachedModelsJson(provider)
        models = if (raw.isBlank()) emptyList() else try {
            ProviderParsers.parseModels(provider, raw)
        } catch (_: Exception) {
            emptyList()
        }
        bindModelSpinner(models)
    }

    private fun bindModelSpinner(list: List<ModelInfo>) {
        val labels = if (list.isEmpty()) listOf("(refresh or type a model id)") else list.map {
            if (it.vision) "${it.id} · vision" else it.id
        }
        val spinner = findViewById<Spinner>(R.id.modelSpinner)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        val current = settings.model(settings.selectedProvider)
        val idx = list.indexOfFirst { it.id == current }
        if (idx >= 0) spinner.setSelection(idx)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (list.isNotEmpty()) {
                    findViewById<EditText>(R.id.manualModel).setText(list[position].id)
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun runBenchmark() {
        save()
        val statsView = findViewById<TextView>(R.id.engineStats)
        statsView.text = "Benchmarking…"
        lifecycleScope.launch {
            try {
                val runtime = CtrlApp.instance.runtime
                withContext(Dispatchers.IO) {
                    runtime.engines.ensureLoaded(
                        modelUri = settings.ggufUri,
                        contextSize = settings.contextSize,
                        threads = settings.threads,
                        gpuLayers = settings.gpuLayers,
                        backend = settings.localBackend,
                    )
                    runtime.engines.llama.generate(
                        dev.sevin.ctrl.inference.GenerateRequest(
                            messages = listOf(dev.sevin.ctrl.inference.ChatTurn("user", "Reply with the word ready.")),
                            maxTokens = 16,
                        ),
                    ) { }
                }
                val stats = runtime.engines.llama.stats()
                statsView.text = "prompt ${"%.1f".format(stats.promptTokPerSec)} tok/s · gen ${"%.1f".format(stats.genTokPerSec)} tok/s · ${stats.backend}"
            } catch (e: Exception) {
                statsView.text = e.message
            }
        }
    }

    private fun copyDebugLog() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("CTRL debug log", CrashReporter.debugLog(this)))
        Toast.makeText(this, "Debug log copied", Toast.LENGTH_SHORT).show()
    }

    private fun cacheModels(provider: ProviderId, list: List<ModelInfo>) {
        val data = JSONArray()
        list.forEach {
            val obj = JSONObject().put("id", it.id).put("name", it.name)
            if (it.vision) obj.put("input_modalities", JSONArray().put("text").put("image"))
            data.put(obj)
        }
        settings.setCachedModelsJson(provider, JSONObject().put("data", data).toString())
    }
}
