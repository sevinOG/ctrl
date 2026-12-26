# CTRL privacy policy

CTRL is a chat client that can operate an Android phone when you ask it to. This note describes what the app reads and where that data goes. It is not a claim of store compliance.

## What CTRL reads

- **Chat messages** you type in CTRL.
- **Accessibility feed**: a text list of on-screen labels, buttons, and fields from the current app, used so the model can choose taps and typing.
- **Screenshots**, only if screenshot fallback is enabled and the text feed is too sparse. Images are downscaled and are not stored in chat history.
- **Provider credentials** you enter, stored with Android EncryptedSharedPreferences when the keystore is available.
- **On-device models** you download or import, kept in app-private storage.

## Where data goes

CTRL has no account server of its own.

- If you choose xAI, Meta, Groq, or OpenRouter, the current request, feed, and optional screenshot go to that provider under the key you supplied.
- If you choose Waerhouse / local PC, the same data goes to the base URL you entered.
- If you choose On-device, inference stays on the phone. Model files are downloaded from Hugging Face only when you tap Download.
- If **Fall back to on-device** is on and the selected provider cannot be reached, CTRL may retry that turn on the phone.

## Permissions

Accessibility, display-over-other-apps, notifications, and screen capture are optional. CTRL asks for each one when you use the related feature. You can refuse them and still open chat.

## Contact

This repository does not collect analytics. Uninstalling CTRL removes app-private models, chat history, and stored keys.
