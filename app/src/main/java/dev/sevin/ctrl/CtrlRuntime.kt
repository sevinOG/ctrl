package dev.sevin.ctrl

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import dev.sevin.ctrl.a11y.CtrlAccessibilityService
import dev.sevin.ctrl.a11y.FeedSnapshot
import dev.sevin.ctrl.a11y.WindowSelector
import dev.sevin.ctrl.service.CtrlForegroundService
import dev.sevin.ctrl.ui.ScreenCaptureActivity
import java.lang.ref.WeakReference
import dev.sevin.ctrl.agent.AgentLoop
import dev.sevin.ctrl.capture.ScreenCaptureManager
import dev.sevin.ctrl.inference.EngineManager
import dev.sevin.ctrl.overlay.OverlayController
import dev.sevin.ctrl.provider.ProviderClient
import dev.sevin.ctrl.safety.ActionLog
import dev.sevin.ctrl.safety.AgentRunStore
import dev.sevin.ctrl.safety.ChatHistoryStore
import dev.sevin.ctrl.safety.CrashReporter
import dev.sevin.ctrl.settings.SecureSettings
import dev.sevin.ctrl.shizuku.NoOpShizukuShellBackend
import dev.sevin.ctrl.shizuku.ShizukuShellBackend
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

data class ChatMessage(val role: String, val text: String)

class CtrlRuntime(context: Context) {
    private val app = context.applicationContext
    val settings = SecureSettings(app)
    val log = ActionLog(app)
    val chatStore = ChatHistoryStore(File(app.filesDir, "chat.jsonl"))
    val runStore = AgentRunStore(File(app.filesDir, "agent_run.json"))
    val capture = ScreenCaptureManager(app)
    val engines = EngineManager(app)
    val client = ProviderClient()
    val shizuku: ShizukuShellBackend = NoOpShizukuShellBackend()
    val overlay = OverlayController(app)
    val agent = AgentLoop(this)

    @Volatile
    var feed: FeedSnapshot = FeedSnapshot(
        WindowSelector.UNKNOWN_PACKAGE,
        """{"pkg":"unknown","locked":0,"n":0,"nodes":[]}""",
        emptyList(),
        0,
        false,
    )

    @Volatile
    var mainActivityForeground: Boolean = false

    @Volatile
    private var mainActivityRef: WeakReference<Activity>? = null

    val messages = CopyOnWriteArrayList<ChatMessage>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    var progress: String = "Idle"

    @Volatile
    var lastRunInterrupted: Boolean = false
        private set

    init {
        restorePersistedState()
    }

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    fun notifyChanged() {
        listeners.forEach { it.invoke() }
    }

    fun append(role: String, text: String) {
        val safe = ChatMessage(role, ChatHistoryStore.sanitize(text))
        if (safe.text.isBlank()) return
        messages += safe
        try {
            chatStore.append(safe)
        } catch (_: Exception) {
        }
        notifyChanged()
    }

    fun clearChat() {
        messages.clear()
        try {
            chatStore.clear()
        } catch (_: Exception) {
        }
        notifyChanged()
    }

    fun acknowledgeInterruption() {
        lastRunInterrupted = false
        notifyChanged()
    }

    fun attachMainActivity(activity: Activity) {
        mainActivityRef = WeakReference(activity)
        mainActivityForeground = true
        overlay.setSuppressedByMainActivity(true)
    }

    fun detachMainActivity(activity: Activity) {
        if (mainActivityRef?.get() === activity) {
            mainActivityRef = null
        }
        mainActivityForeground = false
        overlay.setSuppressedByMainActivity(false)
    }

    fun moveCtrlToBackground() {
        try {
            mainActivityRef?.get()?.moveTaskToBack(true)
        } catch (_: Exception) {
        }
    }

    fun promptScreenshotConsent() {
        try {
            CtrlForegroundService.start(app, CtrlForegroundService.ACTION_PROMPT_CAPTURE)
        } catch (_: Exception) {
        }
        try {
            val intent = Intent(app, ScreenCaptureActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            app.startActivity(intent)
        } catch (_: Exception) {
        }
        log.append("SCREENSHOT consent requested")
    }

    fun notificationsGranted(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ContextCompat.checkSelfPermission(
            app,
            android.Manifest.permission.POST_NOTIFICATIONS,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    fun overlayGranted(): Boolean = Settings.canDrawOverlays(app)

    fun accessibilityOn(): Boolean = CtrlAccessibilityService.instance != null

    private fun restorePersistedState() {
        try {
            messages.addAll(chatStore.load())
        } catch (_: Exception) {
        }
        val interrupted = try {
            runStore.wasInterrupted()
        } catch (_: Exception) {
            false
        }
        if (interrupted) {
            lastRunInterrupted = true
            try {
                runStore.markIdle()
            } catch (_: Exception) {
            }
            val note = "Last run was interrupted (crash)"
            if (messages.none { it.text == note }) {
                append("system", note)
            }
            log.append("INTERRUPTED last run; not auto-resuming")
            CrashReporter.note(app, note)
        }
    }
}
