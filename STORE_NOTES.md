# Store notes

These notes record known distribution constraints. They are not a claim that CTRL complies with any store policy.

## Google Play and AccessibilityService

Google Play restricts AccessibilityService to apps whose core purpose is helping users with disabilities. CTRL uses AccessibilityService to read the screen and perform taps, typing, and navigation for user-requested phone control. That automation use is a common reason Play review rejects or removes similar apps, even with a disclosure screen.

Play also reviews:
- prominent disclosure and consent before accessibility use
- QUERY_ALL_PACKAGES and other sensitive permissions (CTRL does not request QUERY_ALL_PACKAGES)
- foreground service types
- Data safety declarations for screen content sent to a model provider

Do not treat this file as legal advice or as a completed Play declaration.

## Other distribution channels

- **GitHub Releases**: sideload the debug or release APK. Android 13+ sideloads often need App info → Allow restricted settings before Accessibility can be enabled.
- **F-Droid**: possible if the llama.cpp submodule and native build are acceptable to F-Droid's build rules. Models must stay unbundled.
- **Galaxy Store**: Samsung's store has its own review. Accessibility automation may still be restricted.

## Practical recommendation

Until a store review is done, distribute CTRL as a sideloaded APK from GitHub Releases, and keep the first-run disclosure, optional permissions, and privacy note in the repo.
