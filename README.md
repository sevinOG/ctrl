# CTRL

CTRL v0.2.0 is a native Android app that lets you chat with a model that operates the phone through Accessibility. It does not use root.

Package: `dev.sevin.ctrl`  
minSdk 28 · targetSdk 35 · Kotlin · Gradle

## What it does

- Chat in the main activity with a Material 3 top app bar, compact status chips, left/right chat bubbles, and an input bar that respects the keyboard. Stop and Continue appear only when relevant. Clear chat is in the overflow menu. The floating chat head (`SYSTEM_ALERT_WINDOW`) expands into a small panel. The default bubble is 34dp with a 48dp touch target. Settings has a Chat head size slider from 28dp to 56dp. The bubble is hidden while CTRL's main activity is in the foreground so it does not cover the chat list. Drag the bubble to a bottom-center close target, or fling it off a side edge, to hide it. After a drag it otherwise snaps to the nearest side with haptic feedback.
- A persistent foreground notification with Show chat head, Quit CTRL, Stop/Pause, and inline reply (`RemoteInput`). Main chat and Settings also have a Show chat head toggle.
- Control through an `AccessibilityService`: tap, long-press, swipe, scroll, set text, global actions, open app, launch app, open URL, download URL, scroll to text, and wait for text. The model can return up to 5 actions in one response; they run in order and count as one step.
- Primary perception is a compact text feed of the top non-CTRL app window, with short indices so the model can say `tap #12`. If a run starts from CTRL's own activity, CTRL moves to the background and waits for a non-CTRL window, falling back to the launcher. The feed never reports a blank package. CTRL overlay nodes are never used as targets. Type verifies the field text, pastes at most once, and reports a detailed result.
- Screenshot fallback prefers `AccessibilityService.takeScreenshotOfWindow()` on API 34+ so the target app window is captured without CTRL's overlay. Older APIs briefly hide the overlay for the capture, then restore it. The screenshot action waits for the image (about 3 seconds) and attaches a downscaled JPEG to the next model request. If the selected model is not vision-capable, CTRL says so and stays feed-only. MediaProjection is last resort. `FLAG_SECURE` black frames are detected and reported to the model.
- The Chrome/WebView feed includes not-important views and other app windows. After a page load CTRL refreshes until nodes appear. Index taps are preferred; a failed `tap N` reports whether the index was stale or the node was not clickable.
- Hugging Face downloads should resolve the file through `https://huggingface.co/api/models/<repo>` and `download_url` with the `/resolve/main/<file>` link. Downloads ask for confirm only when the file is larger than 2 GB.
- During a run, CTRL can keep the screen on and the device awake. Settings has **Keep screen on while working**, default on. Wake locks are released on done, stop, error, crash, or a 20-minute timeout.
- Each step includes an explicit `device_state` block: `keyguardLocked` from `KeyguardManager.isKeyguardLocked()`, `isInteractive`, and the foreground package. The phone is locked only when `keyguardLocked=true`. A SystemUI-only feed triggers BACK/HOME recovery instead of a locked-phone claim. If the keyguard is really locked and the screen is off, CTRL wakes the screen, requests keyguard dismiss, and asks the user once to unlock.
- Questions about CTRL itself can be answered with `reply` / `done` and no phone action. A `diagnostics` tool returns feed stats, the window list, permission states, and last errors. Saying "try again" or "continue" resumes the previous request with existing context.
- A bounded agent loop with a Stop button that always works. Default ceiling is 40 steps, with a Settings slider from 10 to 100. Waits, feed refreshes, and failed parses do not count as steps. Hitting the ceiling posts a progress summary and offers Continue on the main chat, the chat-head panel, and the notification. The bubble flashes a green play badge while waiting. If the last screen is a confirm/approve dialog, the ceiling grants up to 3 grace steps. A new message during a run is queued into the current context instead of stopping. Each run ends with a report of steps, retries, failures, slow actions, and recoveries.
- During a run the bubble shows a small red dot. Tapping the bubble still opens the chat panel, which has Stop and Continue. The overlay stays `FLAG_NOT_FOCUSABLE` while CTRL is acting, except when the user taps the command field. If a gesture target falls under the open panel, CTRL collapses the panel for that action.
- Confirm dialogs before send, pay/buy/checkout, delete, uninstall, permission/settings-looking actions, and downloads over 2 GB. Settings has **Auto-approve actions** (default off) and **Also auto-approve payments/purchases** (default off). Auto-approved actions are written to the action log and run report. Password fields are never auto-typed. The status line shows `auto` when auto-approve is on.
- Settings has **Run setup again**, which relaunches onboarding for overlay, notifications, restricted settings, accessibility, provider/key setup, and screenshot consent without wiping chat or keys.
- Local action log.
- Chat history is stored as text-only JSON lines in `filesDir`, flushed to disk on every message, and restored on launch. Clear chat in the overflow menu wipes it. Screenshots and base64 payloads are never kept in history or logs.
- If the process dies mid-run, the next launch shows that the last run was interrupted and does not resume actions.

## Providers

Settings (and the chat-head quick switch) can use:

| Provider | Auth | Notes |
| --- | --- | --- |
| xAI (Grok) | API key | `https://api.grok.com/v1` (`api.x.ai` still works as the same API) |
| Meta (Llama / Muse) | API key | `https://api.meta.ai/v1` |
| Groq | API key | `https://api.groq.com/openai/v1` |
| OpenRouter | API key | Key check uses `GET /api/v1/key`. The public `/models` list is not treated as success. |
| Waerhouse / local PC | optional key | Custom OpenAI-compatible base URL. Plain HTTP to Tailscale `100.x` and `*.ts.net` is allowed. |
| On-device | none | llama.cpp GGUF in app-private storage. Download a recommended model or import a file. No models are bundled. |

API keys are stored in `EncryptedSharedPreferences`. Defaults are empty.

Vision screenshots are sent only when screenshots are enabled **and** the selected model reports image input. Otherwise CTRL stays feed-only. Meta's model list currently does not report modalities, so those models stay feed-only unless a later catalog adds that field.

## On-device inference

Local inference sits behind `InferenceEngine` (`load` / `unload`, streaming generate, optional JSON grammar, memory/thermal stats).

v0.2.0 builds llama.cpp in the shared `:runtime` module for `arm64-v8a` with `armv8.2-a+fp16+dotprod+i8mm` and KleidiAI. Vulkan is on by default, with CPU fallback if GPU load fails. OpenCL stays off unless the Adreno SDK is present:

```bash
./gradlew assembleDebug -Pctrl.llama.vulkan=false
./gradlew assembleDebug -Pctrl.llama.opencl=true
```

Settings: local model, backend, context size, threads, GPU layers, and a Benchmark button. The model stays loaded for the duration of a run, then unloads after idle time and on low memory.

Stubs only (not implemented): MediaPipe / LiteRT-LM, MLC, Qualcomm QNN/NPU. A Shizuku shell backend interface is present and unimplemented.

## Setup

1. Install JDK 17+ and Android SDK 35 with NDK 27.
2. Clone with the llama.cpp submodule:

```bash
git clone --recurse-submodules <this-repo>
cd ctrl
```

If the submodule is missing:

```bash
git submodule update --init --recursive
```

The first Vulkan configure downloads Khronos Vulkan-Headers, because the NDK headers are too old for this llama.cpp backend and do not include `vulkan.hpp`.

3. Build:

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`

4. Sideload the APK. Complete onboarding:
   - Display over other apps
   - Notifications
   - Accessibility. On Android 13+, sideloaded apps often need **App info → Allow restricted settings** before Accessibility can be turned on.
   - Screen capture consent (optional; needed only for screenshot fallback). Continue does not depend on it. If you deny the consent dialog, onboarding still continues. Android 14+ consent tokens are single-use, so CTRL never reuses the result Intent.

5. Open Settings, pick a provider, paste a key or Waerhouse URL, tap **Test**, then refresh or type a model id.

### Waerhouse / llama-server over Tailscale

On the PC, run an OpenAI-compatible server, for example llama-server, and put the phone on the same tailnet. In CTRL choose **Waerhouse / local PC** and enter a URL such as:

- `http://100.x.y.z:8080/v1`
- `http://your-pc.tailnet.ts.net:8080/v1`

The key is optional. Cleartext HTTP is enabled so those Tailscale hosts work. Prefer Tailscale rather than exposing the server on the public internet.

### Local GGUF

Choose **On-device**, open **Download or import a model**, and pick Qwen3 1.7B or Qwen2.5 3B. The shared `:runtime` module builds llama.cpp for arm64 with dotprod, i8mm, and KleidiAI, plus a Vulkan backend and CPU fallback. Default context is 4096. Settings has a backend picker and a Benchmark button that reports prompt and generation tok/s. **Fall back to on-device when the selected provider is unreachable** is optional. First launch shows a disclosure screen; accessibility, overlay, notifications, and screenshots are requested when you use those features. See `PRIVACY.md` and `STORE_NOTES.md`.

## Limitations

- Games, Flutter/canvas, and other custom-drawn UIs often expose a sparse accessibility feed. CTRL can fall back to a screenshot, but many models still struggle without a usable node tree.
- Some apps ignore injected accessibility actions or `dispatchGesture` input.
- `FLAG_SECURE` windows (banking, some DRM video, password managers) produce black frames. CTRL notes this to the model and continues with the text feed when one exists.
- Screenshot capture keeps one MediaProjection VirtualDisplay alive after consent. Android 14+ allows `createVirtualDisplay` only once per token. If the projection dies, CTRL asks for re-consent instead of crashing.
- After a crash, the next launch shows a banner with View / Copy / Share. Settings also has Copy debug log. Crash files live in `filesDir/crash/last_crash.txt`.
- Accessibility cannot grant itself. Restricted settings on Android 13+ must be allowed manually for sideloaded APKs.
- On-device llama.cpp uses Vulkan when the phone GPU can load it, otherwise CPU. OpenCL needs the optional flag and the Adreno SDK. LiteRT-LM / Gemma 3n is listed for import; the LiteRT runtime is not linked in this build.
- No Shizuku, no root, no bundled models.

## Tests

Unit tests cover:

- node-tree serializer, including depth and size caps
- tool-call parser
- risky-action classifier
- provider config / key-check parsing
- `InferenceEngine` with a fake engine
- chat history persistence and interrupted-run state
- chat-head snap, magnet, and fling-dismiss math
- chat bubble alignment, collapsible system/run-report cards, and Robolectric screenshots of the main chat, chat head panel, and Settings
- target re-resolution and the agent loop guard
- window selection, lock state, retry phrasing, diagnostics text, screenshot fallback order, and reply/diagnostics tool parsing
- device_state lock reporting, SystemUI-only feed detection, step accounting, continue/retry phrasing, and run reports
- screenshot vision payloads, Hugging Face download URLs, high-level tool parsing, batch step accounting, loop-guard feed hashes, confirm-dialog grace steps, auto-approve rules, Chrome feed refresh, overlay hit testing, and the auto status indicator

On-device native inference cannot be runtime-tested in CI or this VM. The debug build compiles the llama.cpp JNI library for `arm64-v8a`; loading a GGUF and generating tokens still needs a real phone.
