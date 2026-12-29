# JARVIS Android

Standalone Android application for JARVIS. The app stores settings, chat history, memories, logs and runtime data in Android app-private storage under `files/jarvis/`. Termux is not a runtime dependency and is not launched by the app.

## Build

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. GitHub Actions also builds the debug APK.

## Existing Android-native capabilities

- Compose HUD and chat interface.
- App-private settings, chat history and memory.
- Android assistant integration and floating overlay services, subject to Android permissions and OEM restrictions.
- Android audio capture, speech recognition and wake-word/conversation session handling.
- Android TTS fallback and the existing neural TTS model manager.
- Native device intents and automation flows.
- Optional remote AI provider endpoints.

## Runtime boundary

The standalone shell foundation runs non-interactive commands using `/system/bin/sh`, with the working directory constrained to JARVIS app storage. It is not a PTY and does not provide a complete Linux userspace, package manager, Python/Node toolchain or interactive job control.

The following are not yet bundled or fully ported into the Android APK and must not be assumed available offline:

- The Python JARVIS service stack and its complete dependency/runtime environment.
- A full PTY terminal and Linux-compatible command environment.
- The Termux-side vision pipeline and its compatible Android inference path.
- All Termux voice-engine implementations and their model assets.
- The large local LLM weights used by the Termux installation.

Existing Android-native speech, wake-word and TTS features are separate from those missing Termux-side engines. Models absent from the APK and app-private storage cannot be used offline. Android ARM64/Bionic compatibility must be validated for every native binary; Termux binaries cannot simply be copied into an APK.

## Storage

Normal operation does not require Termux or shared-storage access. Android removes app-private runtime data when the app is uninstalled or its data is cleared. Back up important data before uninstalling. A user-controlled export/import flow is not yet implemented.

## Compatibility

Minimum SDK is Android 10 (API 29). Background microphone behavior, overlays, notification access, default-assistant behavior and foreground services are subject to Android and device-vendor restrictions.
