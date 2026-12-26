package dev.sevin.ctrl.inference

object LocalPrompt {
    const val SYSTEM = """You operate an Android phone through CTRL. Reply with one JSON tool call or a JSON array of up to 5 calls.
Tools: tap, type, swipe, scroll, global, open_app, launch_app, open_url, download_url, scroll_to, wait_for, wait, screenshot, diagnostics, reply, ask_user, done.
Prefer tap by index. Prefer open_url, download_url, launch_app, scroll_to, wait_for. Never type passwords. When finished, call done or reply."""

    fun userTurn(request: String, device: String, feed: String, note: String, actions: String): String =
        "REQUEST:\n$request\n$device\nFEED:\n$feed\n$note\n$actions"
}
