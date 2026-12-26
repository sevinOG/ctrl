package dev.sevin.ctrl.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import dev.sevin.ctrl.CtrlApp
import dev.sevin.ctrl.R
import dev.sevin.ctrl.provider.ProviderId

class OverlayController(private val context: Context) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var root: View? = null
    private var params: WindowManager.LayoutParams? = null
    private val refresh: () -> Unit = { handler.post { render() } }

    val showing: Boolean get() = root != null

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    fun show() {
        if (root != null) return
        if (!Settings.canDrawOverlays(context)) return
        val view = LayoutInflater.from(context).inflate(R.layout.overlay_chat_head, null)
        val type = if (Build.VERSION.SDK_INT >= 26) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 180
        }
        params = lp
        root = view
        bind(view, lp)
        wm.addView(view, lp)
        CtrlApp.instance.runtime.addListener(refresh)
        render()
    }

    fun hide() {
        val view = root ?: return
        CtrlApp.instance.runtime.removeListener(refresh)
        runCatching { wm.removeView(view) }
        root = null
        params = null
    }

    fun expand() {
        val view = root ?: return
        view.findViewById<View>(R.id.bubble).visibility = View.GONE
        view.findViewById<View>(R.id.panel).visibility = View.VISIBLE
        setFocusable(true)
        render()
    }

    fun collapse() {
        val view = root ?: return
        view.findViewById<View>(R.id.panel).visibility = View.GONE
        view.findViewById<View>(R.id.bubble).visibility = View.VISIBLE
        setFocusable(false)
    }

    fun showConfirm(reason: String) {
        handler.post {
            expand()
            val view = root ?: return@post
            view.findViewById<View>(R.id.confirmBar).visibility = View.VISIBLE
            view.findViewById<TextView>(R.id.confirmText).text = reason
        }
    }

    fun hideConfirm() {
        handler.post {
            root?.findViewById<View>(R.id.confirmBar)?.visibility = View.GONE
        }
    }

    private fun setFocusable(focusable: Boolean) {
        val view = root ?: return
        val lp = params ?: return
        lp.flags = if (focusable) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        runCatching { wm.updateViewLayout(view, lp) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bind(view: View, lp: WindowManager.LayoutParams) {
        val bubble = view.findViewById<TextView>(R.id.bubble)
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragged = false
        bubble.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > 12) dragged = true
                    lp.x = startX + dx
                    lp.y = startY + dy
                    wm.updateViewLayout(view, lp)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) expand()
                    true
                }
                else -> false
            }
        }
        view.findViewById<Button>(R.id.btnCollapse).setOnClickListener { collapse() }
        view.findViewById<Button>(R.id.btnStop).setOnClickListener {
            CtrlApp.instance.runtime.agent.stop()
        }
        val input = view.findViewById<EditText>(R.id.overlayInput)
        val send = {
            val text = input.text.toString()
            input.setText("")
            CtrlApp.instance.runtime.agent.submit(text)
        }
        view.findViewById<Button>(R.id.btnSend).setOnClickListener { send() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                send(); true
            } else false
        }
        view.findViewById<Button>(R.id.btnConfirm).setOnClickListener {
            CtrlApp.instance.runtime.agent.resolveConfirm(true)
        }
        view.findViewById<Button>(R.id.btnDeny).setOnClickListener {
            CtrlApp.instance.runtime.agent.resolveConfirm(false)
        }
        val spinner = view.findViewById<Spinner>(R.id.providerQuick)
        val labels = ProviderId.entries.map { it.displayName }
        spinner.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, labels)
        spinner.setSelection(ProviderId.entries.indexOf(CtrlApp.instance.runtime.settings.selectedProvider))
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                CtrlApp.instance.runtime.settings.selectedProvider = ProviderId.entries[position]
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun render() {
        val view = root ?: return
        val runtime = CtrlApp.instance.runtime
        view.findViewById<TextView>(R.id.progress).text = runtime.progress
        val chat = runtime.messages.joinToString("\n\n") { "${it.role}: ${it.text}" }
        view.findViewById<TextView>(R.id.chatText).text = chat
        view.findViewById<ScrollView>(R.id.chatScroll).post {
            view.findViewById<ScrollView>(R.id.chatScroll).fullScroll(View.FOCUS_DOWN)
        }
        val spinner = view.findViewById<Spinner>(R.id.providerQuick)
        val idx = ProviderId.entries.indexOf(runtime.settings.selectedProvider)
        if (spinner.selectedItemPosition != idx) spinner.setSelection(idx)
    }
}
