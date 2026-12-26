package dev.sevin.ctrl.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dev.sevin.ctrl.CtrlApp

class CtrlAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = Runnable { publishFeed() }

    override fun onServiceConnected() {
        instance = this
        publishFeed()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        handler.removeCallbacks(refresh)
        handler.postDelayed(refresh, DEBOUNCE_MS)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun currentFeed(): FeedSnapshot = publishFeed()

    fun publishFeed(): FeedSnapshot {
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString().orEmpty()
        val raw = root?.let { toRaw(it) }
        val snapshot = NodeTreeSerializer.serialize(raw, pkg)
        CtrlApp.instance.runtime.feed = snapshot
        return snapshot
    }

    fun tapIndex(index: Int, longPress: Boolean): Boolean {
        val node = CtrlApp.instance.runtime.feed.node(index) ?: return false
        return tapPoint(node.bounds.centerX, node.bounds.centerY, longPress)
    }

    fun tapPoint(x: Int, y: Int, longPress: Boolean): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val duration = if (longPress) 600L else 50L
        val stroke = GestureDescription.StrokeDescription(path, 0, duration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(50, 2000).toLong())
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun scroll(index: Int?, direction: String): Boolean {
        val feed = CtrlApp.instance.runtime.feed
        val target = index?.let { feed.node(it) }
            ?: feed.nodes.firstOrNull { it.scrollable }
        val bounds = target?.bounds ?: Bounds(200, 400, 800, 1400)
        val cx = bounds.centerX
        val cy = bounds.centerY
        val delta = (bounds.height / 3).coerceAtLeast(200)
        return when (direction.lowercase()) {
            "up" -> swipe(cx, cy - delta, cx, cy + delta, 280)
            "left" -> swipe(cx - delta, cy, cx + delta, cy, 280)
            "right" -> swipe(cx + delta, cy, cx - delta, cy, 280)
            else -> swipe(cx, cy + delta, cx, cy - delta, 280)
        }
    }

    fun setText(index: Int?, text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findEditable(root, index) ?: return false
        if (target.isPassword) return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("ctrl", text))
        return target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    fun global(action: String): Boolean {
        val code = when (action.lowercase().replace('-', '_')) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents", "overview" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings", "quicksettings" -> GLOBAL_ACTION_QUICK_SETTINGS
            else -> return false
        }
        return performGlobalAction(code)
    }

    fun openApp(target: String): Boolean {
        val pm = packageManager
        val launch = pm.getLaunchIntentForPackage(target)
            ?: findPackageByLabel(pm, target)?.let { pm.getLaunchIntentForPackage(it) }
            ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        return true
    }

    private fun findPackageByLabel(pm: PackageManager, label: String): String? {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, 0)
        val needle = label.lowercase()
        return apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase() == needle
        }?.activityInfo?.packageName
            ?: apps.firstOrNull {
                it.loadLabel(pm).toString().lowercase().contains(needle)
            }?.activityInfo?.packageName
    }

    private fun findEditable(root: AccessibilityNodeInfo, index: Int?): AccessibilityNodeInfo? {
        if (index != null) {
            val feedNode = CtrlApp.instance.runtime.feed.node(index) ?: return findFocusedEditable(root)
            return findByBounds(root, feedNode.bounds) ?: findFocusedEditable(root)
        }
        return findFocusedEditable(root)
    }

    private fun findFocusedEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isFocused) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findFocusedEditable(child)?.let { return it }
        }
        if (node.isEditable) return node
        return null
    }

    private fun findByBounds(node: AccessibilityNodeInfo, bounds: Bounds): AccessibilityNodeInfo? {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.left == bounds.left && rect.top == bounds.top &&
            rect.right == bounds.right && rect.bottom == bounds.bottom
        ) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findByBounds(child, bounds)?.let { return it }
        }
        return null
    }

    private fun toRaw(node: AccessibilityNodeInfo): RawNode {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val children = ArrayList<RawNode>(node.childCount)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            children += toRaw(child)
        }
        val checked = if (node.isCheckable) node.isChecked else null
        return RawNode(
            className = node.className?.toString().orEmpty(),
            text = node.text?.toString(),
            contentDescription = node.contentDescription?.toString(),
            viewId = node.viewIdResourceName,
            bounds = Bounds(rect.left, rect.top, rect.right, rect.bottom),
            clickable = node.isClickable,
            longClickable = node.isLongClickable,
            editable = node.isEditable,
            scrollable = node.isScrollable,
            checked = checked,
            focused = node.isFocused,
            password = node.isPassword,
            enabled = node.isEnabled,
            children = children,
        )
    }

    companion object {
        const val DEBOUNCE_MS = 180L
        @Volatile
        var instance: CtrlAccessibilityService? = null
    }
}
