package dev.sevin.ctrl.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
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
import android.view.accessibility.AccessibilityWindowInfo
import dev.sevin.ctrl.CtrlApp

class CtrlAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = Runnable { publishFeed() }

    override fun onServiceConnected() {
        instance = this
        serviceInfo = serviceInfo?.apply {
            flags = flags or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        }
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
            val target = targetWindows()
            val pkg = target.packageName
            val raw = snapshotWindows(target)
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

    fun setText(index: Int?, text: String, allowPaste: Boolean): String {
        return try {
            val windows = targetWindows()
            val pkg = windows.packageName.ifBlank { "unknown" }
            if (pkg == TargetResolver.CTRL_PACKAGE || pkg == "unknown") {
                return "no editable found in $pkg"
            }
            val live = collectCandidates(windows)
            val wanted = index?.let { CtrlApp.instance.runtime.feed.node(it) }?.toCandidate(pkg)
            val match = TargetResolver.resolveEditable(wanted, live, pkg)
                ?: return "no editable found in $pkg"
            val target = findLiveNode(windows, match) ?: return "no editable found in $pkg"
            try {
                if (target.isPassword) return "refusing password field in $pkg"
                if (trySetText(target, text)) return "typed and verified"
                target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                val retried = findLiveNode(windows, match) ?: target
                try {
                    if (trySetText(retried, text)) return "typed and verified"
                } finally {
                    if (retried !== target) recycleQuiet(retried)
                }
                if (!allowPaste) return "set_text ignored by app"
                if (pasteOnce(target, text, match, windows)) "pasted" else "set_text ignored by app"
            } finally {
                recycleQuiet(target)
            }
        } catch (e: Exception) {
            "type failed: ${e.message}"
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

    private fun trySetText(node: AccessibilityNodeInfo, text: String): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        refreshNode(node)
        return textLanded(node, text)
    }

    private fun pasteOnce(
        node: AccessibilityNodeInfo,
        text: String,
        match: TargetCandidate,
        windows: TargetWindows,
    ): Boolean {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val previous = try {
            clipboard.primaryClip
        } catch (_: Exception) {
            null
        }
        return try {
            clipboard.setPrimaryClip(ClipData.newPlainText("ctrl", text))
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            refreshNode(node)
            if (textLanded(node, text)) return true
            val again = findLiveNode(windows, match)
            try {
                again != null && textLanded(again, text)
            } finally {
                if (again != null && again !== node) recycleQuiet(again)
            }
        } finally {
            try {
                if (previous != null) clipboard.setPrimaryClip(previous)
                else clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
            } catch (_: Exception) {
            }
        }
    }

    private fun textLanded(node: AccessibilityNodeInfo, expected: String): Boolean {
        val actual = try { node.text?.toString().orEmpty() } catch (_: Exception) { "" }
        val hint = try { node.hintText?.toString().orEmpty() } catch (_: Exception) { "" }
        if (actual.isBlank() || actual == hint) return false
        return actual == expected || actual.contains(expected)
    }

    private fun refreshNode(node: AccessibilityNodeInfo) {
        try {
            node.refresh()
        } catch (_: Exception) {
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

    private fun targetWindows(): TargetWindows {
        val interactive = try {
            windows.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        val appWindow = interactive
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .filter { windowPackage(it) != TargetResolver.CTRL_PACKAGE }
            .maxWithOrNull(compareBy<AccessibilityWindowInfo> { it.isFocused }.thenBy { it.layer })
        val extras = interactive.filter { window ->
            window.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD ||
                window.type == AccessibilityWindowInfo.TYPE_SYSTEM
        }.filter { windowPackage(it) != TargetResolver.CTRL_PACKAGE }
        val appRoot = appWindow?.root
        val pkg = appRoot?.packageName?.toString()
            ?: windowPackage(appWindow).ifBlank {
                rootInActiveWindow?.packageName?.toString().orEmpty()
            }
        val fallback = if (appRoot == null) {
            rootInActiveWindow?.takeIf { it.packageName?.toString() != TargetResolver.CTRL_PACKAGE }
        } else {
            null
        }
        return TargetWindows(
            packageName = if (pkg == TargetResolver.CTRL_PACKAGE) "" else pkg,
            appRoot = appRoot ?: fallback,
            extraRoots = extras.mapNotNull { it.root }.filter {
                it.packageName?.toString() != TargetResolver.CTRL_PACKAGE
            },
        )
    }

    private fun windowPackage(window: AccessibilityWindowInfo?): String {
        if (window == null) return ""
        val root = try { window.root } catch (_: Exception) { null } ?: return ""
        return try {
            root.packageName?.toString().orEmpty()
        } finally {
            recycleQuiet(root)
        }
    }

    private fun snapshotWindows(target: TargetWindows): RawNode? {
        val children = mutableListOf<RawNode>()
        target.appRoot?.let { snapshotTree(it) }?.let { children += it }
        target.extraRoots.forEach { root ->
            snapshotTree(root)?.let { children += it }
        }
        if (children.isEmpty()) return null
        if (children.size == 1) return children.single()
        return RawNode(className = "windows", packageName = target.packageName, children = children)
    }

    private fun collectCandidates(target: TargetWindows): List<TargetCandidate> {
        val out = mutableListOf<TargetCandidate>()
        fun walk(node: AccessibilityNodeInfo) {
            val pkg = try { node.packageName?.toString().orEmpty() } catch (_: Exception) { "" }
            if (pkg == TargetResolver.CTRL_PACKAGE) return
            out += readCandidate(node, pkg.ifBlank { target.packageName })
            for (i in 0 until node.childCount) {
                val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                try {
                    walk(child)
                } finally {
                    recycleQuiet(child)
                }
            }
        }
        target.appRoot?.let { walk(it) }
        target.extraRoots.forEach { walk(it) }
        return out
    }

    private fun findLiveNode(target: TargetWindows, match: TargetCandidate): AccessibilityNodeInfo? {
        fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val pkg = try { node.packageName?.toString().orEmpty() } catch (_: Exception) { "" }
            if (pkg == TargetResolver.CTRL_PACKAGE) return null
            val candidate = readCandidate(node, pkg.ifBlank { target.packageName })
            if (candidate.packageName == match.packageName &&
                candidate.bounds == match.bounds &&
                candidate.className == match.className &&
                candidate.viewId == match.viewId
            ) {
                return AccessibilityNodeInfo.obtain(node)
            }
            for (i in 0 until node.childCount) {
                val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                try {
                    search(child)?.let { return it }
                } finally {
                    recycleQuiet(child)
                }
            }
            return null
        }
        target.appRoot?.let { search(it) }?.let { return it }
        target.extraRoots.forEach { root ->
            search(root)?.let { return it }
        }
        // Bounds may have shifted; fall back to identity without exact rect.
        val live = collectCandidates(target)
        val resolved = TargetResolver.resolve(match, live, target.packageName, editableOnly = match.editable)
            ?: return null
        return findLiveNodeByIdentity(target, resolved)
    }

    private fun findLiveNodeByIdentity(target: TargetWindows, match: TargetCandidate): AccessibilityNodeInfo? {
        fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val pkg = try { node.packageName?.toString().orEmpty() } catch (_: Exception) { "" }
            if (pkg == TargetResolver.CTRL_PACKAGE) return null
            val candidate = readCandidate(node, pkg.ifBlank { target.packageName })
            val sameId = !match.viewId.isNullOrBlank() && candidate.viewId == match.viewId
            val sameHint = !match.hint.isNullOrBlank() && candidate.hint == match.hint
            val overlap = TargetResolver.iou(candidate.bounds, match.bounds) >= 0.3f
            if (candidate.editable == match.editable && (sameId || sameHint || overlap) &&
                candidate.className == match.className
            ) {
                return AccessibilityNodeInfo.obtain(node)
            }
            for (i in 0 until node.childCount) {
                val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                try {
                    search(child)?.let { return it }
                } finally {
                    recycleQuiet(child)
                }
            }
            return null
        }
        target.appRoot?.let { search(it) }?.let { return it }
        target.extraRoots.forEach { root ->
            search(root)?.let { return it }
        }
        return null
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
                val pkg = try { walk.node.packageName?.toString().orEmpty() } catch (_: Exception) { "" }
                if (pkg == TargetResolver.CTRL_PACKAGE) continue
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
            hint = try { node.hintText?.toString() } catch (_: Exception) { null },
            packageName = try { node.packageName?.toString().orEmpty() } catch (_: Exception) { "" },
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

    private fun readCandidate(node: AccessibilityNodeInfo, fallbackPkg: String): TargetCandidate {
        val raw = readNode(node)
        return TargetCandidate(
            packageName = raw.packageName.ifBlank { fallbackPkg },
            viewId = raw.viewId,
            className = raw.className,
            text = raw.text,
            hint = raw.hint,
            contentDescription = raw.contentDescription,
            bounds = raw.bounds,
            editable = raw.editable,
            focused = raw.focused,
        )
    }

    private fun IndexedNode.toCandidate(packageName: String) = TargetCandidate(
        packageName = packageName,
        viewId = viewId,
        className = className,
        text = text,
        hint = hint,
        contentDescription = contentDescription,
        bounds = bounds,
        editable = editable,
        focused = focused,
    )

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

    private data class TargetWindows(
        val packageName: String,
        val appRoot: AccessibilityNodeInfo?,
        val extraRoots: List<AccessibilityNodeInfo>,
    )

    companion object {
        const val DEBOUNCE_MS = 180L
        const val MAX_VISIT = 800
        @Volatile
        var instance: CtrlAccessibilityService? = null
    }
}
