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
        return try {
            val root = rootInActiveWindow
            val pkg = root?.packageName?.toString().orEmpty()
            val raw = root?.let { snapshotTree(it) }
            val snapshot = NodeTreeSerializer.serialize(raw, pkg)
            CtrlApp.instance.runtime.feed = snapshot
            snapshot
        } catch (e: Exception) {
            val fallback = NodeTreeSerializer.serialize(null, "")
            CtrlApp.instance.runtime.feed = fallback
            CtrlApp.instance.runtime.log.append("FEED_ERROR ${e.javaClass.simpleName}: ${e.message}")
            fallback
        }
    }

    fun tapIndex(index: Int, longPress: Boolean): Boolean {
        val node = CtrlApp.instance.runtime.feed.node(index) ?: return false
        return tapPoint(node.bounds.centerX, node.bounds.centerY, longPress)
    }

    fun tapPoint(x: Int, y: Int, longPress: Boolean): Boolean {
        return try {
            val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            val duration = if (longPress) 600L else 50L
            val stroke = GestureDescription.StrokeDescription(path, 0, duration)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(gesture, null, null)
        } catch (_: Exception) {
            false
        }
    }

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean {
        return try {
            val path = Path().apply {
                moveTo(x1.toFloat(), y1.toFloat())
                lineTo(x2.toFloat(), y2.toFloat())
            }
            val stroke = GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(50, 2000).toLong())
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        } catch (_: Exception) {
            false
        }
    }

    fun scroll(index: Int?, direction: String): Boolean {
        return try {
            val feed = CtrlApp.instance.runtime.feed
            val target = index?.let { feed.node(it) }
                ?: feed.nodes.firstOrNull { it.scrollable }
            val bounds = target?.bounds ?: Bounds(200, 400, 800, 1400)
            val cx = bounds.centerX
            val cy = bounds.centerY
            val delta = (bounds.height / 3).coerceAtLeast(200)
            when (direction.lowercase()) {
                "up" -> swipe(cx, cy - delta, cx, cy + delta, 280)
                "left" -> swipe(cx - delta, cy, cx + delta, cy, 280)
                "right" -> swipe(cx + delta, cy, cx - delta, cy, 280)
                else -> swipe(cx, cy + delta, cx, cy - delta, 280)
            }
        } catch (_: Exception) {
            false
        }
    }

    fun setText(index: Int?, text: String): Boolean {
        return try {
            val root = rootInActiveWindow ?: return false
            try {
                val target = findEditable(root, index) ?: return false
                try {
                    if (target.isPassword) return false
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                    }
                    if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
                    target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("ctrl", text))
                    target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                } finally {
                    recycleQuiet(target)
                }
            } finally {
                recycleQuiet(root)
            }
        } catch (_: Exception) {
            false
        }
    }

    fun global(action: String): Boolean {
        return try {
            val code = when (action.lowercase().replace('-', '_')) {
                "back" -> GLOBAL_ACTION_BACK
                "home" -> GLOBAL_ACTION_HOME
                "recents", "overview" -> GLOBAL_ACTION_RECENTS
                "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
                "quick_settings", "quicksettings" -> GLOBAL_ACTION_QUICK_SETTINGS
                else -> return false
            }
            performGlobalAction(code)
        } catch (_: Exception) {
            false
        }
    }

    fun openApp(target: String): Boolean {
        return try {
            val pm = packageManager
            val launch = pm.getLaunchIntentForPackage(target)
                ?: findPackageByLabel(pm, target)?.let { pm.getLaunchIntentForPackage(it) }
                ?: return false
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
            true
        } catch (_: Exception) {
            false
        }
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
        return try {
            if (node.isEditable && node.isFocused) return AccessibilityNodeInfo.obtain(node)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try {
                    findFocusedEditable(child)?.let { return it }
                } finally {
                    recycleQuiet(child)
                }
            }
            if (node.isEditable) AccessibilityNodeInfo.obtain(node) else null
        } catch (_: Exception) {
            null
        }
    }

    private fun findByBounds(node: AccessibilityNodeInfo, bounds: Bounds): AccessibilityNodeInfo? {
        return try {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.left == bounds.left && rect.top == bounds.top &&
                rect.right == bounds.right && rect.bottom == bounds.bottom
            ) {
                return AccessibilityNodeInfo.obtain(node)
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try {
                    findByBounds(child, bounds)?.let { return it }
                } finally {
                    recycleQuiet(child)
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun snapshotTree(root: AccessibilityNodeInfo): RawNode? {
        data class Walk(
            val node: AccessibilityNodeInfo,
            val depth: Int,
            val parent: MutableRaw?,
        )

        var builtRoot: MutableRaw? = null
        val stack = ArrayDeque<Walk>()
        stack.addLast(Walk(root, 0, null))
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_VISIT) {
            val walk = stack.removeLast()
            visited++
            try {
                val holder = MutableRaw(readNode(walk.node))
                if (walk.parent == null) builtRoot = holder else walk.parent.children += holder
                if (walk.depth < NodeTreeSerializer.DEFAULT_MAX_DEPTH) {
                    for (i in walk.node.childCount - 1 downTo 0) {
                        val child = try {
                            walk.node.getChild(i)
                        } catch (_: Exception) {
                            null
                        } ?: continue
                        stack.addLast(Walk(child, walk.depth + 1, holder))
                    }
                }
            } catch (_: Exception) {
            } finally {
                if (walk.node !== root) recycleQuiet(walk.node)
            }
        }
        recycleQuiet(root)
        return builtRoot?.freeze()
    }

    private fun readNode(node: AccessibilityNodeInfo): RawNode {
        val rect = Rect()
        try {
            node.getBoundsInScreen(rect)
        } catch (_: Exception) {
        }
        val checked = try {
            if (node.isCheckable) node.isChecked else null
        } catch (_: Exception) {
            null
        }
        return RawNode(
            className = try { node.className?.toString().orEmpty() } catch (_: Exception) { "" },
            text = try { node.text?.toString() } catch (_: Exception) { null },
            contentDescription = try { node.contentDescription?.toString() } catch (_: Exception) { null },
            viewId = try { node.viewIdResourceName } catch (_: Exception) { null },
            bounds = Bounds(rect.left, rect.top, rect.right, rect.bottom),
            clickable = try { node.isClickable } catch (_: Exception) { false },
            longClickable = try { node.isLongClickable } catch (_: Exception) { false },
            editable = try { node.isEditable } catch (_: Exception) { false },
            scrollable = try { node.isScrollable } catch (_: Exception) { false },
            checked = checked,
            focused = try { node.isFocused } catch (_: Exception) { false },
            password = try { node.isPassword } catch (_: Exception) { false },
            enabled = try { node.isEnabled } catch (_: Exception) { true },
        )
    }

    private fun recycleQuiet(node: AccessibilityNodeInfo?) {
        if (node == null) return
        try {
            @Suppress("DEPRECATION")
            node.recycle()
        } catch (_: Exception) {
        }
    }

    private class MutableRaw(private val base: RawNode) {
        val children = mutableListOf<MutableRaw>()

        fun freeze(): RawNode = base.copy(children = children.map { it.freeze() })
    }

    companion object {
        const val DEBOUNCE_MS = 180L
        const val MAX_VISIT = 800
        @Volatile
        var instance: CtrlAccessibilityService? = null
    }
}
