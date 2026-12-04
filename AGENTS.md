Read PLAN.md and TODO.md before starting; update them and this file when you finish.

# WaveFlow

Android floating voice-dictation and continuous AI text-correction app (Wispr Flow UX + local on-device ASR & LLM from WaveKey).

## Build & Test

- Unit tests (all modules): `./gradlew :core:test :voice:testDebugUnitTest :app:testDebugUnitTest`
- Build debug APK: `./gradlew :app:assembleDebug`
- Install on emulator: `adb install -r app/build/outputs/apk/debug/app-debug.apk`
- Lint: `./gradlew :app:lintDebug`

## Module Map

- `core/` — Pure Kotlin JVM: `DictationStateMachine`, `TranscriptCleaner`, `TextFixer`, `RefinementValidator`, `CommitPlanner`, `ModelCatalog`, `PackInstaller`.
- `voice/` — Android ASR (`VoiceSessionController`, `AudioCapture`, Parakeet TDT via sherpa-onnx), model downloads (`ModelDownloadWorker`, `ModelStore`), `SettingsRepository`.
- `llm/` — Local Qwen 3 0.6B refiner running in isolated `:llm` process behind `ILlmRefiner.aidl` (LiteRT-LM).
- `app/` — WaveFlow Android app:
  - `com.waveflow.app.WaveFlowApp` — `Application` implementing `VoiceRuntimeHost` + `RefinerModelHost`.
  - `com.waveflow.app.field` — `LiveStreamBuffer`, `FieldBridge`, `WaveFlowAccessibilityService`.
  - `com.waveflow.app.voice` — `ContinuousSpeechSession` (Google Voice / System SpeechRecognizer continuous loop), `FlowVoiceCoordinator` (routes Local Parakeet vs System/Google Voice + live streaming).
  - `com.waveflow.app.fix` — `ContinuousAiFixController` (toggleable auto-fixing via `TextFixer` + `:llm` Qwen 3 with undo).
  - `com.waveflow.app.overlay` — `FloatingPillService`, `FloatingPillView` (draggable, edge-snapping Wispr Flow-style mic + AI fix pill with waveform).
  - `com.waveflow.app.ui` — Jetpack Compose Material 3 companion app (Home + Permissions + Live Playground + Models & Engine settings).

## Conventions & Gotchas

- `WaveFlowAccessibilityService` uses `ACTION_SET_TEXT` + `ACTION_SET_SELECTION` with a self-write guard (`SELF_WRITE_GUARD_MS`) so its own writes never re-trigger `ContinuousAiFixController`.
- `LiveStreamBuffer` verifies committed text matches before replacing on late LLM refinement so user edits after a commit are never clobbered.
- Every coroutine scope in services/controllers carries a `CoroutineExceptionHandler`.
- `FloatingPillService` declares `foregroundServiceType="microphone|specialUse"` for Android 14+/15 compatibility.
- `FloatingPillService` detaches its `TYPE_APPLICATION_OVERLAY` window (`windowManager.removeView`) whenever hidden or when a protected system screen (Settings, SystemUI, PermissionController, PackageInstaller) is active so Android tapjacking protection never blocks Developer options, Wireless debugging, or permission dialogs; `WaveFlowAccessibilityService` also respects `FlowPreferences.pillUserStopped` so stopping/quitting WaveFlow is never undone on the next field focus.
