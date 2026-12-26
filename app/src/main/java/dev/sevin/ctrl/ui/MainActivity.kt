package dev.sevin.ctrl.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.Manifest
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import dev.sevin.ctrl.ChatMessage
import dev.sevin.ctrl.CtrlApp
import dev.sevin.ctrl.R
import dev.sevin.ctrl.a11y.CtrlAccessibilityService
import dev.sevin.ctrl.safety.CrashReporter
import dev.sevin.ctrl.service.CtrlForegroundService

class MainActivity : AppCompatActivity() {
    private lateinit var adapter: ChatAdapter
    private val refresh = { runOnUiThread { render() } }
    private val notifyPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!CtrlApp.instance.runtime.settings.disclosureAccepted) {
            startActivity(Intent(this, DisclosureActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        WindowInsetsHelper.edgeToEdge(
            this,
            findViewById(R.id.mainRoot),
            top = findViewById(R.id.toolbar),
            bottom = findViewById(R.id.inputBar),
        )
        adapter = ChatAdapter()
        val list = findViewById<RecyclerView>(R.id.chatList)
        list.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        list.adapter = adapter

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.inflateMenu(R.menu.main_toolbar)
        toolbar.overflowIcon?.setTint(getColor(R.color.ctrl_text))
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_settings -> {
                    startActivity(Intent(this, SettingsActivity::class.java)); true
                }
                R.id.action_log -> {
                    startActivity(Intent(this, ActionLogActivity::class.java)); true
                }
                R.id.action_clear_chat -> {
                    CtrlApp.instance.runtime.clearChat(); true
                }
                else -> false
            }
        }
        findViewById<Chip>(R.id.chipOverlay).setOnClickListener {
            val chip = findViewById<Chip>(R.id.chipOverlay)
            setChatHeadVisible(chip.isChecked)
        }
        findViewById<MaterialButton>(R.id.btnStop).setOnClickListener {
            CtrlApp.instance.runtime.agent.stop("stopped: user", "stopped: user")
        }
        findViewById<MaterialButton>(R.id.btnContinue).setOnClickListener {
            CtrlApp.instance.runtime.agent.continueRun()
        }
        findViewById<View>(R.id.btnCrashView).setOnClickListener { viewCrash() }
        findViewById<View>(R.id.btnCrashCopy).setOnClickListener { copyCrash() }
        findViewById<View>(R.id.btnCrashShare).setOnClickListener { shareCrash() }
        val input = findViewById<EditText>(R.id.input)
        val send = {
            val text = input.text.toString()
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (CtrlAccessibilityService.instance == null && text.isNotBlank()) {
                Toast.makeText(this, "Enable CTRL accessibility to operate the phone. Chat still works for questions.", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            input.setText("")
            CtrlApp.instance.runtime.agent.submit(text)
        }
        findViewById<ImageButton>(R.id.btnSend).setOnClickListener { send() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                send(); true
            } else false
        }
        handleIntent(intent)
        bindCrashBanner()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        CtrlApp.instance.runtime.addListener(refresh)
        render()
        bindCrashBanner()
    }

    override fun onResume() {
        super.onResume()
        CtrlApp.instance.runtime.attachMainActivity(this)
        render()
    }

    override fun onPause() {
        CtrlApp.instance.runtime.detachMainActivity(this)
        super.onPause()
    }

    override fun onStop() {
        CtrlApp.instance.runtime.removeListener(refresh)
        super.onStop()
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_EXPAND, false) == true) {
            CtrlApp.instance.runtime.overlay.expand()
        }
    }

    private fun setChatHeadVisible(visible: Boolean) {
        val runtime = CtrlApp.instance.runtime
        if (visible) {
            if (!Settings.canDrawOverlays(this)) {
                findViewById<Chip>(R.id.chipOverlay).isChecked = false
                startActivity(Intent(this, OnboardingActivity::class.java))
                return
            }
            runtime.settings.chatHeadVisible = true
            CtrlForegroundService.start(this, CtrlForegroundService.ACTION_SHOW_HEAD)
        } else if (runtime.overlay.showing) {
            runtime.overlay.dismissFromUser()
        } else {
            runtime.settings.chatHeadVisible = false
        }
    }

    private fun bindCrashBanner() {
        val crash = CrashReporter.readLastCrash(this)
        val interrupted = CtrlApp.instance.runtime.lastRunInterrupted
        val banner = findViewById<View>(R.id.crashBanner)
        if (crash == null && !interrupted) {
            banner.visibility = View.GONE
            return
        }
        banner.visibility = View.VISIBLE
        val text = buildString {
            if (interrupted) append("Last run was interrupted (crash)")
            if (crash != null) {
                if (isNotEmpty()) append(". ")
                append("A crash report is available.")
            }
        }
        findViewById<TextView>(R.id.crashBannerText).text = text
    }

    private fun crashPayload(): String {
        val crash = CrashReporter.readLastCrash(this)
        val interrupted = if (CtrlApp.instance.runtime.lastRunInterrupted) {
            "Last run was interrupted (crash)\n\n"
        } else {
            ""
        }
        return interrupted + (crash ?: CrashReporter.debugLog(this))
    }

    private fun viewCrash() {
        val body = crashPayload()
        val scroll = ScrollView(this)
        val text = TextView(this).apply {
            setPadding(32, 24, 32, 24)
            setTextIsSelectable(true)
            this.text = body
        }
        scroll.addView(text)
        AlertDialog.Builder(this)
            .setTitle("Crash report")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun copyCrash() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("CTRL crash", crashPayload()))
        Toast.makeText(this, "Crash report copied", Toast.LENGTH_SHORT).show()
    }

    private fun shareCrash() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "CTRL crash report")
            putExtra(Intent.EXTRA_TEXT, crashPayload())
        }
        startActivity(Intent.createChooser(send, "Share crash report"))
    }

    private fun render() {
        val runtime = CtrlApp.instance.runtime
        adapter.submit(runtime.messages.toList())
        val a11yOn = CtrlAccessibilityService.instance != null
        findViewById<Chip>(R.id.chipProgress).text = runtime.progress.ifBlank { "Idle" }
        findViewById<Chip>(R.id.chipProvider).text = runtime.settings.selectedProvider.displayName
        findViewById<Chip>(R.id.chipA11y).text = if (a11yOn) "a11y on" else "a11y off"
        val overlayChip = findViewById<Chip>(R.id.chipOverlay)
        overlayChip.isChecked = runtime.settings.chatHeadVisible
        overlayChip.text = if (runtime.settings.chatHeadVisible) "Chat head on" else "Chat head off"
        findViewById<Chip>(R.id.chipAuto).visibility =
            if (runtime.settings.autoApproveActions) View.VISIBLE else View.GONE
        val running = runtime.agent.running
        val canContinue = runtime.agent.canContinue
        findViewById<View>(R.id.runActions).visibility =
            if (running || canContinue) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnStop).visibility = if (running) View.VISIBLE else View.GONE
        findViewById<View>(R.id.btnContinue).visibility = if (canContinue) View.VISIBLE else View.GONE
        findViewById<RecyclerView>(R.id.chatList).scrollToPosition((adapter.itemCount - 1).coerceAtLeast(0))
        bindCrashBanner()
    }

    companion object {
        const val EXTRA_EXPAND = "expand"
    }
}

private class ChatAdapter : RecyclerView.Adapter<ChatAdapter.Holder>() {
    private val items = mutableListOf<ChatMessage>()
    private val expanded = mutableSetOf<Int>()

    fun submit(next: List<ChatMessage>) {
        items.clear()
        items.addAll(next)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_chat, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        ChatBubbleBinder.bind(
            holder.itemView,
            item,
            expanded = position in expanded,
            onToggle = {
                if (position in expanded) expanded.remove(position) else expanded.add(position)
                notifyItemChanged(position)
            },
        )
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view)
}
