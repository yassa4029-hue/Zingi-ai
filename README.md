# NOVA AI

Android chat app (Kotlin, Views + Material 3) over `NovaCore` -> `Router` -> `Provider`s.
Only **Gemini** is connected (`gemini-3.8-flash`, `generateContent`). ChatGPT/Claude/Grok routes exist in the
router table but have no provider registered, so they are skipped.

## Build
```
./gradlew test
./gradlew assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
```
## Secrets
No API key lives in the repo. Enter your Gemini key in the app's Settings (stored encrypted via Android Keystore).
Release signing reads `NOVA_KEYSTORE_FILE`, `NOVA_KEYSTORE_PASSWORD`, `NOVA_KEY_ALIAS`, `NOVA_KEY_PASSWORD`; never commit a keystore.
