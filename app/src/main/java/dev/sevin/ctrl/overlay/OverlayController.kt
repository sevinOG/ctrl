package dev.sevin.ctrl.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import dev.sevin.ctrl.CtrlApp
import dev.sevin.ctrl.R
import dev.sevin.ctrl.provider.ProviderId
import dev.sevin.ctrl.ui.ChatBubbleBinder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class OverlayController(private val context: Context) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var root: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var closeTarget: View? = null
    private var closeParams: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null
    private var agentMode = false
    private var suppressedByMain = false
    private var keepScreenOn = false
    private var panelWasExpanded = false
    private var hiddenForCapture = false
    private var playFlash: ValueAnimator? = null
    private val refresh: () -> Unit = { handler.post { render() } }

    val showing: Boolean get() = root != null

    fun setSuppressedByMainActivity(suppressed: Boolean) {
        suppressedByMain = suppressed
        handler.post {
            if (suppressed) {
                hide()
            } else if (CtrlApp.instance.runtime.settings.chatHeadVisible) {
                show()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    fun show() {
        if (root != null) return
        if (suppressedByMain) return
        if (!Settings.canDrawOverlays(context)) return
        val view = LayoutInflater.from(context).inflate(R.layout.overlay_chat_head, null)
        val lp = overlayParams(focusable = false).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8)
            y = dp(160)
        }
        params = lp
        root = view
        bind(view, lp)
        wm.addView(view, lp)
        applyBubbleSize()
        CtrlApp.instance.runtime.addListener(refresh)
        render()
        CtrlApp.instance.runtime.notifyChanged()
    }

    fun applyBubbleSize() {
        val view = root ?: return
        val visual = dp(CtrlApp.instance.runtime.settings.chatHeadSizeDp)
        val touch = dp(maxOf(CtrlApp.instance.runtime.settings.chatHeadSizeDp, 48))
        val hit = view.findViewById<FrameLayout>(R.id.bubbleHit)
        val bubble = view.findViewById<TextView>(R.id.bubble)
        hit.layoutParams = FrameLayout.LayoutParams(touch, touch)
        bubble.layoutParams = FrameLayout.LayoutParams(visual, visual, Gravity.CENTER)
        bubble.textSize = (CtrlApp.instance.runtime.settings.chatHeadSizeDp * 0.38f).coerceIn(11f, 20f)
        hit.requestLayout()
        params?.let { runCatching { wm.updateViewLayout(view, it) } }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        keepScreenOn = enabled
        handler.post {
            val view = root ?: return@post
            val lp = params ?: return@post
            lp.flags = overlayFlags(lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0)
            runCatching { wm.updateViewLayout(view, lp) }
        }
    }

    fun setAgentMode(enabled: Boolean) {
        agentMode = enabled
        handler.post {
            if (root != null) setFocusable(false)
            render()
        }
    }

    fun collapseIfCovering(x: Int, y: Int): Boolean {
        val rect = overlayBounds() ?: return false
        if (!OverlayHit.covers(rect, x, y)) return false
        return collapseForGesture()
    }

    fun collapseIfCoveringSegment(x1: Int, y1: Int, x2: Int, y2: Int): Boolean {
        val rect = overlayBounds() ?: return false
        if (!OverlayHit.segmentHits(rect, x1, y1, x2, y2)) return false
        return collapseForGesture()
    }

    fun restoreAfterGesture() {
        if (!panelWasExpanded) return
        panelWasExpanded = false
        runOnMainSync { expandInternal(focusable = false) }
    }

    fun hideForCapture() {
        runOnMainSync {
            val view = root ?: return@runOnMainSync
            hiddenForCapture = true
            view.visibility = View.INVISIBLE
        }
        try {
            Thread.sleep(16)
        } catch (_: InterruptedException) {
        }
    }

    fun restoreAfterCapture() {
        runOnMainSync {
            val view = root ?: return@runOnMainSync
            if (hiddenForCapture) {
                view.visibility = View.VISIBLE
                hiddenForCapture = false
            }
        }
    }

    private fun collapseForGesture(): Boolean {
        var collapsed = false
        runOnMainSync {
            val view = root ?: return@runOnMainSync
            val panel = view.findViewById<View>(R.id.panel)
            panelWasExpanded = panel.visibility == View.VISIBLE
            if (panelWasExpanded) {
                panel.visibility = View.GONE
                view.findViewById<View>(R.id.bubbleHit).visibility = View.VISIBLE
                setFocusable(false)
                collapsed = true
            }
        }
        if (collapsed) {
            try {
                Thread.sleep(16)
            } catch (_: InterruptedException) {
            }
        }
        return collapsed
    }

    private fun overlayBounds(): OverlayRect? {
        val view = root ?: return null
        val lp = params ?: return null
        val width = view.width.takeIf { it > 0 } ?: view.measuredWidth
        val height = view.height.takeIf { it > 0 } ?: view.measuredHeight
        if (width <= 0 || height <= 0) return null
        return OverlayRect(lp.x, lp.y, lp.x + width, lp.y + height)
    }

    private fun runOnMainSync(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
            return
        }
        val latch = CountDownLatch(1)
        handler.post {
            try {
                block()
            } finally {
                latch.countDown()
            }
        }
        latch.await(500, TimeUnit.MILLISECONDS)
    }

    fun hide() {
        hideCloseTarget()
        snapAnimator?.cancel()
        snapAnimator = null
        val view = root ?: return
        CtrlApp.instance.runtime.removeListener(refresh)
        runCatching { wm.removeView(view) }
        root = null
        params = null
        CtrlApp.instance.runtime.notifyChanged()
    }

    fun dismissFromUser() {
        val runtime = CtrlApp.instance.runtime
        if (runtime.agent.running) {
            runtime.agent.stop("stopped by closing chat head", "stopped by closing chat head")
        }
        runtime.settings.chatHeadVisible = false
        hide()
        runtime.log.append("chat head closed")
    }

    fun expand() {
        expandInternal(focusable = !agentMode)
    }

    private fun expandInternal(focusable: Boolean) {
        val view = root ?: return
        view.findViewById<View>(R.id.bubbleHit).visibility = View.GONE
        view.findViewById<View>(R.id.panel).visibility = View.VISIBLE
        setFocusable(focusable)
        render()
    }

    fun collapse() {
        val view = root ?: return
        view.findViewById<View>(R.id.panel).visibility = View.GONE
        view.findViewById<View>(R.id.bubbleHit).visibility = View.VISIBLE
        setFocusable(false)
        snapToNearestSide(haptic = false)
    }

    fun showConfirm(reason: String) {
        handler.post {
            if (root == null) show()
            val view = root ?: return@post
            view.findViewById<View>(R.id.bubbleHit).visibility = View.GONE
            view.findViewById<View>(R.id.panel).visibility = View.VISIBLE
            setFocusable(false)
            view.findViewById<View>(R.id.confirmBar).visibility = View.VISIBLE
            view.findViewById<TextView>(R.id.confirmText).text = reason
            render()
        }
    }

    fun hideConfirm() {
        handler.post {
            root?.findViewById<View>(R.id.confirmBar)?.visibility = View.GONE
            if (agentMode) setFocusable(false)
        }
    }

    private fun setFocusable(focusable: Boolean) {
        val view = root ?: return
        val lp = params ?: return
        lp.flags = overlayFlags(focusable)
        runCatching { wm.updateViewLayout(view, lp) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bind(view: View, lp: WindowManager.LayoutParams) {
        val bubble = view.findViewById<View>(R.id.bubbleHit)
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragged = false
        var magnetized = false
        var tracker: VelocityTracker? = null
        bubble.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    downX = event.rawX
                    downY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragged = false
                    magnetized = false
                    tracker = VelocityTracker.obtain().also { it.addMovement(event) }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    tracker?.addMovement(event)
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (abs(dx) + abs(dy) > dp(6)) {
                        if (!dragged) showCloseTarget()
                        dragged = true
                    }
                    if (dragged) {
                        val size = bubbleSizePx()
                        var nextX = startX + dx
                        var nextY = startY + dy
                        val target = closeCenter()
                        val bubbleCx = nextX + size / 2f
                        val bubbleCy = nextY + size / 2f
                        val magnetR = dp(88).toFloat()
                        if (OverlayGestures.inRadius(bubbleCx, bubbleCy, target.first, target.second, magnetR)) {
                            val pulled = OverlayGestures.magnetize(
                                bubbleCx, bubbleCy, target.first, target.second, magnetR,
                            )
                            nextX = (pulled.first - size / 2f).toInt()
                            nextY = (pulled.second - size / 2f).toInt()
                            if (!magnetized) {
                                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                magnetized = true
                            }
                        } else {
                            magnetized = false
                        }
                        lp.x = nextX
                        lp.y = nextY
                        runCatching { wm.updateViewLayout(view, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracker?.addMovement(event)
                    tracker?.computeCurrentVelocity(1000)
                    val vx = tracker?.xVelocity ?: 0f
                    tracker?.recycle()
                    tracker = null
                    hideCloseTarget()
                    if (!dragged) {
                        expand()
                    } else {
                        val size = bubbleSizePx()
                        val screen = screenSize()
                        val target = closeCenter()
                        val overClose = OverlayGestures.inRadius(
                            lp.x + size / 2f,
                            lp.y + size / 2f,
                            target.first,
                            target.second,
                            dp(40).toFloat(),
                        )
                        val flung = OverlayGestures.flungOffEdge(lp.x, size, screen.first, vx)
                        if (overClose || flung) {
                            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            dismissFromUser()
                        } else {
                            snapToNearestSide(haptic = true)
                        }
                    }
                    true
                }
                else -> false
            }
        }
        view.findViewById<View>(R.id.btnCollapse).setOnClickListener { collapse() }
        view.findViewById<View>(R.id.btnStop).setOnClickListener {
            CtrlApp.instance.runtime.agent.stop("stopped: user", "stopped: user")
        }
        view.findViewById<View>(R.id.btnContinue).setOnClickListener {
            CtrlApp.instance.runtime.agent.continueRun()
        }
        val input = view.findViewById<EditText>(R.id.overlayInput)
        input.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                setFocusable(true)
                input.requestFocus()
            }
            false
        }
        input.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus && agentMode) setFocusable(false)
        }
        val send = {
            val text = input.text.toString()
            input.setText("")
            CtrlApp.instance.runtime.agent.submit(text)
        }
        view.findViewById<View>(R.id.btnSend).setOnClickListener { send() }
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

    private fun snapToNearestSide(haptic: Boolean) {
        val view = root ?: return
        val lp = params ?: return
        val size = bubbleSizePx()
        val screen = screenSize()
        val targetX = OverlayGestures.nearestSideX(lp.x, size, screen.first, dp(6))
        val targetY = OverlayGestures.clampY(lp.y, size, screen.second, dp(24))
        if (haptic) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        animateTo(targetX, targetY)
    }

    private fun animateTo(targetX: Int, targetY: Int) {
        val view = root ?: return
        val lp = params ?: return
        snapAnimator?.cancel()
        val startX = lp.x
        val startY = lp.y
        snapAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 160
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                lp.x = (startX + (targetX - startX) * t).toInt()
                lp.y = (startY + (targetY - startY) * t).toInt()
                runCatching { wm.updateViewLayout(view, lp) }
            }
            start()
        }
    }

    @SuppressLint("InflateParams")
    private fun showCloseTarget() {
        if (closeTarget != null) return
        val view = LayoutInflater.from(context).inflate(R.layout.overlay_close_target, null)
        val lp = overlayParams(focusable = false).apply {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(36)
            width = dp(56)
            height = dp(56)
        }
        closeTarget = view
        closeParams = lp
        runCatching { wm.addView(view, lp) }
    }

    private fun hideCloseTarget() {
        val view = closeTarget ?: return
        runCatching { wm.removeView(view) }
        closeTarget = null
        closeParams = null
    }

    private fun closeCenter(): Pair<Float, Float> {
        val screen = screenSize()
        val size = dp(56)
        val cx = screen.first / 2f
        val cy = screen.second - dp(36) - size / 2f
        return cx to cy
    }

    private fun render() {
        val view = root ?: return
        val runtime = CtrlApp.instance.runtime
        val auto = if (runtime.settings.autoApproveActions) " · auto" else ""
        view.findViewById<TextView>(R.id.progress).text = runtime.progress + auto
        view.findViewById<View>(R.id.runDot).visibility =
            if (runtime.agent.running) View.VISIBLE else View.GONE
        val play = view.findViewById<View>(R.id.playBadge)
        play.visibility = if (runtime.agent.canContinue) View.VISIBLE else View.GONE
        if (runtime.agent.canContinue) startPlayFlash(play) else stopPlayFlash(play)
        view.findViewById<View>(R.id.btnStop).visibility =
            if (runtime.agent.running) View.VISIBLE else View.GONE
        view.findViewById<View>(R.id.btnContinue).visibility =
            if (runtime.agent.canContinue) View.VISIBLE else View.GONE
        val bubbles = view.findViewById<LinearLayout>(R.id.chatBubbles)
        bubbles.removeAllViews()
        runtime.messages.forEach { message ->
            val item = ChatBubbleBinder.inflate(bubbles)
            ChatBubbleBinder.bind(item, message, expanded = true, compact = true)
            bubbles.addView(item)
        }
        view.findViewById<ScrollView>(R.id.chatScroll).post {
            view.findViewById<ScrollView>(R.id.chatScroll).fullScroll(View.FOCUS_DOWN)
        }
        val spinner = view.findViewById<Spinner>(R.id.providerQuick)
        val idx = ProviderId.entries.indexOf(runtime.settings.selectedProvider)
        if (spinner.selectedItemPosition != idx) spinner.setSelection(idx)
    }

    private fun startPlayFlash(play: View) {
        if (playFlash?.isRunning == true) return
        playFlash = ValueAnimator.ofFloat(1f, 0.25f).apply {
            duration = 500
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { play.alpha = it.animatedValue as Float }
            start()
        }
    }

    private fun stopPlayFlash(play: View) {
        playFlash?.cancel()
        playFlash = null
        play.alpha = 1f
    }

    private fun overlayParams(focusable: Boolean): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= 26) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            overlayFlags(focusable),
            PixelFormat.TRANSLUCENT,
        )
    }

    private fun overlayFlags(focusable: Boolean): Int {
        var base = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        if (keepScreenOn) base = base or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        return if (focusable) {
            base
        } else {
            base or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
    }

    private fun screenSize(): Pair<Int, Int> {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        return metrics.widthPixels to metrics.heightPixels
    }

    private fun bubbleSizePx(): Int {
        val laidOut = root?.findViewById<View>(R.id.bubbleHit)?.width ?: 0
        if (laidOut > 0) return laidOut
        return dp(maxOf(CtrlApp.instance.runtime.settings.chatHeadSizeDp, 48))
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
