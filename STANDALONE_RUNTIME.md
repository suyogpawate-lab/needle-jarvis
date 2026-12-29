# Standalone Android runtime migration

## Non-negotiable runtime boundary

The Android app must own its runtime, processes, files, models and service lifecycle.
Termux is not a runtime dependency. Removing Termux must not prevent startup, speech,
vision, local inference, the terminal, or access to JARVIS data.

## Foundation added in this batch

- `StandaloneRuntime` creates an app-private JARVIS data tree under
  `files/jarvis/` and rejects paths that escape that directory.
- `StandaloneShell` runs non-interactive commands through Android's
  `/system/bin/sh`, with JARVIS-private HOME/TMPDIR and a bounded timeout.
- This shell runner is not represented as a full terminal emulator. A PTY-backed
  terminal with persistent sessions, resize, signals and job control remains required.

## Runtime packaging work still required

The Termux package tree cannot be copied blindly into an APK. Each executable and
native library must be rebuilt or validated for Android ARM64/Bionic and the app's
sandbox. The complete offline payload must be versioned and integrity-checked.

Required payload groups:
- Python interpreter and compatible wheels/native extensions for the embedded JARVIS core.
- Voice: TTS engines and voices, STT models/engines, wakeword models, and VAD.
- Vision models and compatible inference runtimes.
- Local language models and tokenizer assets.
- Integration modules and their configuration templates.

Large model payloads should be delivered as an offline install bundle or split APK
asset packs, not silently fetched after installation. The install must report exactly
which payloads are present and which are unavailable.

## Migration order

1. Introduce app-private runtime and shell foundation.
2. Replace every TermuxBridge call site with app-owned process/service APIs.
3. Add a real PTY terminal and session lifecycle.
4. Port/package Python and native runtime components for Android ARM64.
5. Integrate voice, wakeword, VAD, STT, TTS and vision with model manifests.
6. Add explicit user-selected export to Termux via Android's document provider;
   export must not be required for normal operation.
7. Run Android 10 device tests, including the acceptance test with Termux absent.
