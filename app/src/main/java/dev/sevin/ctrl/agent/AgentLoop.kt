package dev.sevin.ctrl.agent

import android.os.Build
import dev.sevin.ctrl.CtrlRuntime
import dev.sevin.ctrl.a11y.CtrlAccessibilityService
import dev.sevin.ctrl.a11y.LockState
import dev.sevin.ctrl.capture.ScreenshotPolicy
import dev.sevin.ctrl.capture.ScreenshotResult
import dev.sevin.ctrl.capture.ScreenshotStep
import dev.sevin.ctrl.inference.ChatTurn
import dev.sevin.ctrl.inference.GenerateEvent
import dev.sevin.ctrl.inference.GenerateRequest
import dev.sevin.ctrl.inference.LlamaCppEngine
import dev.sevin.ctrl.provider.ModelInfo
import dev.sevin.ctrl.provider.ProviderId
import dev.sevin.ctrl.provider.ProviderParsers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

class AgentLoop(private val runtime: CtrlRuntime) {
    private val exceptionHandler = CoroutineExceptionHandler { _, error ->
        runtime.append("system", "Agent error: ${error.message}")
        runtime.log.append("AGENT_ERROR ${error.javaClass.simpleName}: ${error.message}")
        runtime.progress = "Idle"
        runtime.notifyChanged()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + exceptionHandler)
    private val stopFlag = AtomicBoolean(false)
    private val pauseFlag = AtomicBoolean(false)
    private var job: Job? = null
    private var confirmWait: CompletableDeferred<Boolean>? = null
    private val loopGuard = LoopGuard()
    private val recentActions = ArrayDeque<String>()
    private var clipboardFallbacks = 0
    private var lastActionResult: String = ""
    private var lastRequest: String = ""
    private var currentRequest: String = ""

    val running: Boolean get() = job?.isActive == true

    fun submit(userText: String) {
        if (userText.isBlank()) return
        runtime.append("user", userText)
        val resolved = RetryRequest.resolve(userText, lastRequest)
        if (RetryRequest.isRetry(userText) && lastRequest.isNotBlank()) {
            runtime.append("system", "Retrying previous request.")
        } else {
            lastRequest = userText
        }
        currentRequest = resolved
        if (running) return
        startLoop()
    }

    fun stop(message: String = "stopped: user", logLine: String = "stopped: user") {
        stopFlag.set(true)
        pauseFlag.set(false)
        runtime.engines.llama.stop()
        confirmWait?.complete(false)
        job?.cancel()
        try {
            runtime.runStore.markIdle()
        } catch (_: Exception) {
        }
        runtime.progress = "Stopped"
        runtime.append("system", message)
        runtime.log.append(logLine)
        runtime.notifyChanged()
    }

    fun pause() {
        pauseFlag.set(true)
        runtime.progress = "Paused"
        runtime.notifyChanged()
    }

    fun resume() {
        pauseFlag.set(false)
        if (!running) startLoop()
        runtime.notifyChanged()
    }

    fun resolveConfirm(accepted: Boolean) {
        confirmWait?.complete(accepted)
    }

    private fun startLoop() {
        stopFlag.set(false)
        pauseFlag.set(false)
        loopGuard.reset()
        recentActions.clear()
        clipboardFallbacks = 0
        lastActionResult = ""
        runtime.overlay.setAgentMode(true)
        job = scope.launch { runLoop() }
    }

    private suspend fun runLoop() {
        var lastImage: String? = null
        try {
            runtime.runStore.markRunning(runtime.messages.lastOrNull { it.role == "user" }?.text.orEmpty())
            val settings = runtime.settings
            val config = settings.currentConfig()
            ProviderParsers.validateConfig(config)?.let {
                runtime.append("system", it)
                return
            }
            if (config.provider != ProviderId.LOCAL && config.model.isBlank()) {
                runtime.append("system", "Pick a model in Settings.")
                return
            }

            preparePerception()

            val maxSteps = settings.maxSteps
            var screenshotRequested = false

            for (step in 1..maxSteps) {
                if (stopFlag.get()) break
                while (pauseFlag.get() && !stopFlag.get()) delay(150)
                if (stopFlag.get()) break

                runtime.progress = "Step $step / $maxSteps"
                runtime.notifyChanged()
                runtime.overlay.setAgentMode(true)

                val a11y = CtrlAccessibilityService.instance
                if (a11y == null) {
                    runtime.append("system", "Enable CTRL accessibility first.")
                    break
                }
                val feed = try {
                    withContext(Dispatchers.Main) { a11y.currentFeed() }
                } catch (e: Exception) {
                    runtime.log.append("FEED_ERROR ${e.message}")
                    runtime.feed
                }
                val sparse = feed.isSparse(settings.sparseThreshold)
                val visionOk = settings.screenshotsEnabled && modelSupportsVision(config.provider)
                var feedNote = ""
                if ((screenshotRequested || sparse) && settings.screenshotsEnabled) {
                    val shot = captureScreenshot()
                    when {
                        shot.secureBlack -> feedNote = "Screenshot is black (FLAG_SECURE or protected surface)."
                        shot.error != null && shot.jpeg == null -> feedNote = shot.error ?: "Screenshot failed"
                        else -> {
                            lastImage = if (visionOk) shot.base64 else null
                            feedNote = if (visionOk) {
                                "Screenshot attached."
                            } else {
                                "Screenshot captured, but the current model does not report vision; feed only."
                            }
                        }
                    }
                    screenshotRequested = false
                    runtime.log.append("SCREENSHOT ${feedNote.take(80)}")
                }

                val turn = try {
                    complete(config.provider, feed.json, feedNote, lastImage)
                } catch (e: Exception) {
                    runtime.append("system", "stopped: error ${e.message}")
                    runtime.log.append("MODEL_ERROR ${e.message}")
                    break
                } finally {
                    lastImage = null
                }

                if (turn.assistantText.isNotBlank() && turn.calls.isEmpty()) {
                    runtime.append("assistant", turn.assistantText)
                }

                if (turn.calls.isEmpty()) {
                    if (turn.assistantText.isBlank()) runtime.append("assistant", "(no action)")
                    break
                }

                var finished = false
                for (call in turn.calls) {
                    if (stopFlag.get()) break
                    val target = when (call) {
                        is ToolCall.Tap -> call.index?.let { feed.node(it) }
                        is ToolCall.TypeText -> call.index?.let { feed.node(it) }
                        else -> null
                    }
                    val risk = RiskyActionClassifier.classify(call, target)
                    if (risk.blocked) {
                        runtime.append("system", risk.reason)
                        runtime.log.append("BLOCK ${call.name} ${risk.reason}")
                        continue
                    }
                    if (risk.requiresConfirm) {
                        val ok = awaitConfirm("${risk.reason}: ${describe(call)}")
                        if (!ok) {
                            runtime.append("system", "Denied: ${describe(call)}")
                            runtime.log.append("DENY ${describe(call)}")
                            finished = true
                            break
                        }
                    }
                    val screenBefore = feed.json
                    val result = execute(call)
                    lastActionResult = result
                    rememberAction("${describe(call)} -> $result")
                    runtime.log.append("STEP $step ${describe(call)} -> $result")
                    runtime.progress = "Step $step / $maxSteps: ${call.name}"
                    runtime.notifyChanged()
                    val screenAfter = try {
                        withContext(Dispatchers.Main) { a11y.currentFeed().json }
                    } catch (_: Exception) {
                        screenBefore
                    }
                    if (call !is ToolCall.AskUser && call !is ToolCall.Done &&
                        call !is ToolCall.Reply && call !is ToolCall.Diagnostics &&
                        loopGuard.observe(LoopGuard.signature(call), result, screenAfter)
                    ) {
                        runtime.append(
                            "assistant",
                            "I repeated the same action without progress ($result). What should I do next?",
                        )
                        runtime.append("system", "stopped: loop guard")
                        runtime.log.append("stopped: loop guard")
                        finished = true
                        break
                    }
                    when (call) {
                        is ToolCall.Screenshot -> screenshotRequested = true
                        is ToolCall.AskUser -> {
                            runtime.append("assistant", call.question)
                            finished = true
                        }
                        is ToolCall.Done -> {
                            runtime.append("assistant", call.summary.ifBlank { "Done." })
                            finished = true
                        }
                        is ToolCall.Reply -> {
                            runtime.append("assistant", call.text.ifBlank { turn.assistantText.ifBlank { "OK." } })
                            finished = true
                        }
                        is ToolCall.Diagnostics -> {
                            runtime.append("assistant", result)
                        }
                        else -> {}
                    }
                    if (finished) break
                }
                if (finished) break
                if (step == maxSteps) {
                    runtime.append("system", "stopped: max steps")
                    runtime.log.append("stopped: max steps")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runtime.append("system", "stopped: error ${e.message}")
            runtime.log.append("AGENT_ERROR ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            lastImage = null
            runtime.overlay.setAgentMode(false)
            try {
                runtime.runStore.markIdle()
            } catch (_: Exception) {
            }
            runtime.progress = "Idle"
            runtime.notifyChanged()
        }
    }

    private fun rememberAction(line: String) {
        recentActions.addLast(line)
        while (recentActions.size > 3) recentActions.removeFirst()
    }

    private fun actionContext(): String {
        if (recentActions.isEmpty() && lastActionResult.isBlank()) return ""
        return buildString {
            if (lastActionResult.isNotBlank()) {
                append("Last action result: ").append(lastActionResult).append('\n')
            }
            if (recentActions.isNotEmpty()) {
                append("Last 3 actions and results:\n")
                recentActions.forEach { append("- ").append(it).append('\n') }
            }
        }
    }

    private suspend fun complete(
        provider: ProviderId,
        feedJson: String,
        feedNote: String,
        imageB64: String?,
    ): ParsedTurn {
        val system = SYSTEM_PROMPT
        val history = runtime.messages.takeLast(16)
        if (provider == ProviderId.LOCAL) {
            runtime.engines.ensureLoaded(runtime.settings)
            runtime.engines.touch()
            val messages = mutableListOf(ChatTurn("system", system))
            history.forEach { messages += ChatTurn(it.role, it.text) }
            messages += ChatTurn(
                "user",
                "REQUEST:\n$currentRequest\nFEED:\n$feedJson\n$feedNote\nlock=${LockState.describe(runtime.feed.locked)}\n${actionContext()}Reply with one JSON tool call. Use reply or done for questions that need no phone action.",
            )
            val out = StringBuilder()
            runtime.engines.llama.generate(
                GenerateRequest(messages, grammar = LlamaCppEngine.TOOL_GRAMMAR, maxTokens = 256),
            ) { event ->
                when (event) {
                    is GenerateEvent.Token -> out.append(event.text)
                    is GenerateEvent.Completed -> if (out.isEmpty()) out.append(event.text)
                    is GenerateEvent.Failed -> throw IllegalStateException(event.message)
                }
            }
            return ToolCallParser.parseContent(out.toString())
        }

        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", system))
        history.forEach {
            messages.put(JSONObject().put("role", it.role).put("content", it.text))
        }
        messages.put(
            JSONObject().put("role", "user").put(
                "content",
                "User request:\n$currentRequest\nCurrent screen feed (use #index to tap):\n$feedJson\n$feedNote\nlock=${LockState.describe(runtime.feed.locked)}\n${actionContext()}",
            ),
        )
        val body = runtime.client.chat(
            runtime.settings.currentConfig(),
            messages,
            TOOLS,
            imageB64,
        )
        return ToolCallParser.parseChatCompletion(body)
    }

    private suspend fun execute(call: ToolCall): String {
        val a11y = CtrlAccessibilityService.instance ?: return "accessibility unavailable"
        return try {
            withContext(Dispatchers.Main) {
                when (call) {
                    is ToolCall.Tap -> {
                        val ok = if (call.index != null) a11y.tapIndex(call.index, call.longPress)
                        else if (call.x != null && call.y != null) a11y.tapPoint(call.x, call.y, call.longPress)
                        else false
                        if (ok) "ok" else "tap failed"
                    }
                    is ToolCall.TypeText -> {
                        val allowPaste = clipboardFallbacks < 3
                        val typed = a11y.setText(call.index, call.text, allowPaste)
                        if (typed.startsWith("pasted")) clipboardFallbacks++
                        if (!allowPaste && typed == "set_text ignored by app") {
                            "clipboard fallback cap reached"
                        } else {
                            typed
                        }
                    }
                    is ToolCall.Swipe -> if (a11y.swipe(call.x1, call.y1, call.x2, call.y2, call.durationMs)) "ok" else "swipe failed"
                    is ToolCall.Scroll -> if (a11y.scroll(call.index, call.direction)) "ok" else "scroll failed"
                    is ToolCall.Global -> if (a11y.global(call.action)) "ok" else "global failed"
                    is ToolCall.OpenApp -> if (a11y.openApp(call.target)) "ok" else "open_app failed"
                    is ToolCall.Wait -> {
                        delay(call.ms.coerceIn(50, 10_000).toLong())
                        "ok"
                    }
                    is ToolCall.Screenshot -> "screenshot requested"
                    is ToolCall.AskUser -> "asked user"
                    is ToolCall.Done -> "done"
                    is ToolCall.Reply -> "replied"
                    is ToolCall.Diagnostics -> collectDiagnostics()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "error: ${e.message}"
        }
    }

    private suspend fun awaitConfirm(reason: String): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        confirmWait = deferred
        runtime.overlay.showConfirm(reason)
        runtime.progress = "Waiting for confirm"
        runtime.notifyChanged()
        val result = deferred.await()
        runtime.overlay.hideConfirm()
        confirmWait = null
        return result
    }

    private fun modelSupportsVision(provider: ProviderId): Boolean {
        if (provider == ProviderId.LOCAL) return false
        val model = runtime.settings.model(provider)
        val cached = runtime.settings.cachedModelsJson(provider)
        if (cached.isBlank() || model.isBlank()) return false
        return try {
            ProviderParsers.parseModels(provider, cached).firstOrNull { it.id == model }?.vision == true
        } catch (_: Exception) {
            false
        }
    }

    private fun describe(call: ToolCall): String = when (call) {
        is ToolCall.Tap -> "tap ${call.index ?: "${call.x},${call.y}"}"
        is ToolCall.TypeText -> "type '${call.text.take(40)}'"
        is ToolCall.Swipe -> "swipe"
        is ToolCall.Scroll -> "scroll ${call.direction}"
        is ToolCall.Global -> "global ${call.action}"
        is ToolCall.OpenApp -> "open ${call.target}"
        is ToolCall.Wait -> "wait ${call.ms}"
        is ToolCall.Screenshot -> "screenshot"
        is ToolCall.AskUser -> "ask"
        is ToolCall.Done -> "done"
        is ToolCall.Reply -> "reply"
        is ToolCall.Diagnostics -> "diagnostics"
    }

    private suspend fun preparePerception() {
        if (runtime.mainActivityForeground) {
            withContext(Dispatchers.Main) { runtime.moveCtrlToBackground() }
            delay(280)
        }
        val a11y = CtrlAccessibilityService.instance ?: return
        repeat(16) {
            val ready = try {
                withContext(Dispatchers.Main) { a11y.hasUsableAppWindow() }
            } catch (_: Exception) {
                false
            }
            if (ready) return
            delay(150)
        }
        try {
            withContext(Dispatchers.Main) { a11y.global("home") }
        } catch (_: Exception) {
        }
        delay(320)
        repeat(12) {
            val ready = try {
                withContext(Dispatchers.Main) { a11y.hasUsableAppWindow() }
            } catch (_: Exception) {
                false
            }
            if (ready) return
            delay(150)
        }
        try {
            val windows = withContext(Dispatchers.Main) { a11y.describeWindows() }
            runtime.log.append("WINDOW_LIST $windows")
        } catch (_: Exception) {
        }
    }

    private suspend fun captureScreenshot(): ScreenshotResult {
        val a11y = CtrlAccessibilityService.instance
        val first = ScreenshotPolicy.firstStep(
            sdkInt = Build.VERSION.SDK_INT,
            a11yConnected = a11y != null,
            screenshotsEnabled = runtime.settings.screenshotsEnabled,
        )
        if (first == ScreenshotStep.USE_A11Y && a11y != null) {
            val a11yShot = try {
                withContext(Dispatchers.IO) {
                    if (Build.VERSION.SDK_INT >= 30) a11y.captureA11yScreenshot()
                    else ScreenshotResult(null, null, false, "a11y screenshot requires API 30")
                }
            } catch (e: Exception) {
                ScreenshotResult(null, null, false, e.message ?: "a11y screenshot failed")
            }
            if (a11yShot.jpeg != null) return a11yShot
            runtime.log.append("SCREENSHOT a11y miss: ${a11yShot.error}")
        }
        if (runtime.capture.ready) {
            val projected = try {
                withContext(Dispatchers.IO) { runtime.capture.capture() }
            } catch (e: Exception) {
                runtime.capture.stop()
                ScreenshotResult(null, null, false, e.message ?: "projection screenshot failed")
            }
            if (projected.jpeg != null) return projected
            runtime.log.append("SCREENSHOT projection miss: ${projected.error}")
        }
        runtime.promptScreenshotConsent()
        runtime.append("system", "Screenshot needs permission. Allow it from the notification if the prompt does not appear.")
        repeat(40) {
            if (runtime.capture.ready) {
                return try {
                    withContext(Dispatchers.IO) { runtime.capture.capture() }
                } catch (e: Exception) {
                    ScreenshotResult(null, null, false, e.message ?: "screenshot failed after consent")
                }
            }
            delay(200)
        }
        return ScreenshotResult(null, null, false, "screenshot consent requested")
    }

    private fun collectDiagnostics(): String {
        val a11y = CtrlAccessibilityService.instance
        val feed = runtime.feed
        val report = DiagnosticsReport(
            versionName = "0.1.4",
            feedPackage = feed.packageName.ifBlank { "unknown" },
            feedNodes = feed.nodes.size,
            feedMeaningful = feed.meaningfulCount,
            feedSparse = feed.isSparse(runtime.settings.sparseThreshold),
            locked = a11y?.isKeyguardLocked() ?: LockState.isLocked(feed.locked),
            windowList = a11y?.describeWindows() ?: feed.windowList.ifBlank { "(accessibility off)" },
            accessibilityOn = runtime.accessibilityOn(),
            overlayGranted = runtime.overlayGranted(),
            overlayShowing = runtime.overlay.showing,
            notificationsGranted = runtime.notificationsGranted(),
            screenshotsEnabled = runtime.settings.screenshotsEnabled,
            a11yScreenshotAvailable = a11y?.canTakeA11yScreenshot() == true,
            mediaProjectionReady = runtime.capture.ready,
            lastErrors = runtime.log.lastLines(12),
            lastActionResult = lastActionResult,
            progress = runtime.progress,
        )
        return report.render()
    }

    companion object {
        const val SYSTEM_PROMPT = """You operate an Android phone through CTRL. You receive a compact accessibility feed. Each node has index i. Prefer tap/type by index.
Tools: tap {index|x,y,long}, type {text,index}, swipe {x1,y1,x2,y2}, scroll {index,direction}, global {action: back|home|recents|notifications|quick_settings}, open_app {target}, wait {ms}, screenshot, diagnostics, reply {text}, ask_user {question}, done {summary}.
If the user asks a question about CTRL itself, what is broken, or anything that needs no phone action, call diagnostics and/or reply. Do not tap or open apps for those questions.
The phone is locked only when the feed field locked is 1. Status bar or SystemUI nodes do not mean the phone is locked.
Never type into password fields. Ask before send, pay, delete, uninstall, or permission changes.
Read the last action result. If type did not land, do not keep retrying the same type call.
If the feed is sparse, call screenshot. When finished, call done or reply."""

        val TOOLS: JSONArray = JSONArray().apply {
            fun tool(name: String, desc: String, props: JSONObject, required: List<String> = emptyList()) {
                put(
                    JSONObject()
                        .put("type", "function")
                        .put(
                            "function",
                            JSONObject()
                                .put("name", name)
                                .put("description", desc)
                                .put(
                                    "parameters",
                                    JSONObject()
                                        .put("type", "object")
                                        .put("properties", props)
                                        .put("required", JSONArray(required)),
                                ),
                        ),
                )
            }
            tool("tap", "Tap a node index or coordinates", JSONObject()
                .put("index", JSONObject().put("type", "integer"))
                .put("x", JSONObject().put("type", "integer"))
                .put("y", JSONObject().put("type", "integer"))
                .put("long", JSONObject().put("type", "boolean")))
            tool("type", "Set text in an editable field", JSONObject()
                .put("text", JSONObject().put("type", "string"))
                .put("index", JSONObject().put("type", "integer")), listOf("text"))
            tool("swipe", "Swipe between coordinates", JSONObject()
                .put("x1", JSONObject().put("type", "integer"))
                .put("y1", JSONObject().put("type", "integer"))
                .put("x2", JSONObject().put("type", "integer"))
                .put("y2", JSONObject().put("type", "integer")))
            tool("scroll", "Scroll a node or the screen", JSONObject()
                .put("index", JSONObject().put("type", "integer"))
                .put("direction", JSONObject().put("type", "string")))
            tool("global", "Global navigation action", JSONObject()
                .put("action", JSONObject().put("type", "string")), listOf("action"))
            tool("open_app", "Open an app by name or package", JSONObject()
                .put("target", JSONObject().put("type", "string")), listOf("target"))
            tool("wait", "Wait milliseconds", JSONObject()
                .put("ms", JSONObject().put("type", "integer")))
            tool("screenshot", "Request a screenshot fallback", JSONObject())
            tool("diagnostics", "Return CTRL feed stats, windows, permissions, and last errors", JSONObject())
            tool("reply", "Answer the user without taking a phone action", JSONObject()
                .put("text", JSONObject().put("type", "string")), listOf("text"))
            tool("ask_user", "Ask the user a question", JSONObject()
                .put("question", JSONObject().put("type", "string")), listOf("question"))
            tool("done", "Finish the task", JSONObject()
                .put("summary", JSONObject().put("type", "string")))
        }
    }
}
