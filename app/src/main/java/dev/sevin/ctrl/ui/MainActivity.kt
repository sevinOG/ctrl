package dev.sevin.ctrl.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import dev.sevin.ctrl.ChatMessage
import dev.sevin.ctrl.CtrlApp
import dev.sevin.ctrl.R
import dev.sevin.ctrl.a11y.CtrlAccessibilityService
import dev.sevin.ctrl.service.CtrlForegroundService

class MainActivity : AppCompatActivity() {
    private lateinit var adapter: ChatAdapter
    private val refresh = { runOnUiThread { render() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        adapter = ChatAdapter()
        val list = findViewById<RecyclerView>(R.id.chatList)
        list.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        list.adapter = adapter

        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<Button>(R.id.btnLog).setOnClickListener {
            startActivity(Intent(this, ActionLogActivity::class.java))
        }
        findViewById<Button>(R.id.btnOverlay).setOnClickListener { startOverlay() }
        findViewById<Button>(R.id.btnStop).setOnClickListener {
            CtrlApp.instance.runtime.agent.stop()
        }
        val input = findViewById<EditText>(R.id.input)
        val send = {
            val text = input.text.toString()
            input.setText("")
            CtrlApp.instance.runtime.agent.submit(text)
        }
        findViewById<Button>(R.id.btnSend).setOnClickListener { send() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                send(); true
            } else false
        }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        CtrlApp.instance.runtime.addListener(refresh)
        render()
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

    private fun startOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            return
        }
        ContextCompat.startForegroundService(this, Intent(this, CtrlForegroundService::class.java))
    }

    private fun render() {
        val runtime = CtrlApp.instance.runtime
        adapter.submit(runtime.messages.toList())
        val a11y = if (CtrlAccessibilityService.instance != null) "accessibility on" else "accessibility off"
        val overlay = if (runtime.overlay.showing) "overlay on" else "overlay off"
        val provider = runtime.settings.selectedProvider.displayName
        findViewById<TextView>(R.id.statusText).text =
            "${runtime.progress} · $provider · $a11y · $overlay"
        findViewById<RecyclerView>(R.id.chatList).scrollToPosition((adapter.itemCount - 1).coerceAtLeast(0))
    }

    companion object {
        const val EXTRA_EXPAND = "expand"
    }
}

private class ChatAdapter : RecyclerView.Adapter<ChatAdapter.Holder>() {
    private val items = mutableListOf<ChatMessage>()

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
        holder.bubble.text = "${item.role}: ${item.text}"
        holder.bubble.setBackgroundResource(
            if (item.role == "user") R.drawable.bg_bubble_user else R.drawable.bg_bubble_assistant,
        )
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val bubble: TextView = view.findViewById(R.id.bubble)
    }
}
