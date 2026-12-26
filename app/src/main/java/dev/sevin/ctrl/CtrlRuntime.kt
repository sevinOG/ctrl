package dev.sevin.ctrl

import android.content.Context
import dev.sevin.ctrl.a11y.FeedSnapshot
import dev.sevin.ctrl.agent.AgentLoop
import dev.sevin.ctrl.capture.ScreenCaptureManager
import dev.sevin.ctrl.inference.EngineManager
import dev.sevin.ctrl.overlay.OverlayController
import dev.sevin.ctrl.provider.ProviderClient
import dev.sevin.ctrl.safety.ActionLog
import dev.sevin.ctrl.settings.SecureSettings
import dev.sevin.ctrl.shizuku.NoOpShizukuShellBackend
import dev.sevin.ctrl.shizuku.ShizukuShellBackend
import java.util.concurrent.CopyOnWriteArrayList

data class ChatMessage(val role: String, val text: String)

class CtrlRuntime(context: Context) {
    val settings = SecureSettings(context)
    val log = ActionLog(context)
    val capture = ScreenCaptureManager(context)
    val engines = EngineManager(context)
    val client = ProviderClient()
    val shizuku: ShizukuShellBackend = NoOpShizukuShellBackend()
    val overlay = OverlayController(context)
    val agent = AgentLoop(this)

    @Volatile
    var feed: FeedSnapshot = FeedSnapshot("", """{"pkg":"","n":0,"nodes":[]}""", emptyList(), 0, false)

    val messages = CopyOnWriteArrayList<ChatMessage>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    var progress: String = "Idle"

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
        messages += ChatMessage(role, text)
        notifyChanged()
    }
}
