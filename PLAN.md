# WaveFlow Architecture & Design Plan

## Product Goal
Build an Android app with Wispr Flow's single-pill floating voice-input experience, powered by WaveKey's local on-device AI stack:
- **Mic button**: Continuous listening with live streaming into any focused input field, supporting both **System/Google Voice** (live partial streaming, instant zero-download) and **Local Parakeet TDT 0.6B** (100% offline via sherpa-onnx).
- **AI Fix button**: Toggleable continuous auto-correction that immediately fixes the current field and keeps fixing at word/sentence boundaries using WaveKey's deterministic `TextFixer` rules + local **Qwen 3 0.6B** (LiteRT-LM in `:llm` process), with one-tap Undo.

## Architecture Decisions
1. **Floating Overlay + Accessibility Service (not a replacement IME)**:
   - Users keep their preferred keyboard; `FloatingPillService` renders a draggable, edge-snapping dark-glass pill over any app.
   - `WaveFlowAccessibilityService` observes the focused editable `AccessibilityNodeInfo` and injects live partial/final/corrected text via `ACTION_SET_TEXT` + `ACTION_SET_SELECTION`.
   - Fallback: if no editable field is focused (or `ACTION_SET_TEXT` is unsupported), text is copied to clipboard with a clear status toast.
2. **Reuse `:core`, `:voice`, `:llm` from WaveKey**:
   - All three modules are already IME-agnostic and battle-tested.
   - Isolated `:llm` process keeps Qwen 3 OOMs from crashing the overlay or accessibility service.
3. **Pure-Kotlin `LiveStreamBuffer` for safe live streaming**:
   - Tracks `prefix`, `livePartial`, `suffix`, and committed utterance spans.
   - Late LLM refinements verify the committed substring is still unchanged before replacing, fixing WaveKey's known late-refinement clobber bug.
4. **Continuous Listening Loop for System/Google Voice**:
   - Android's `SpeechRecognizer` ends after one utterance. `ContinuousSpeechSession` automatically restarts listening after `onResults` (and transient `ERROR_NO_MATCH` / `ERROR_SPEECH_TIMEOUT`) with a short cooldown until the user explicitly taps Stop.
   - Prefers `SpeechRecognizer.createOnDeviceSpeechRecognizer` on API 31+ when available, falling back to `SpeechRecognizer.createSpeechRecognizer`.
5. **In-App Live Playground**:
   - The companion app's Home screen includes a live multiline sandbox field wired to the same `FieldBridge` (and also reachable via AccessibilityService), allowing zero-friction testing of live streaming and continuous AI Fix on emulator and device.

## Rejected Alternatives
- **Custom IME**: Rejected because user wants Wispr Flow's floating-button UX that works alongside any existing keyboard.
- **Cloud LLM API**: Rejected; core requirement is local on-device LLM (Qwen 3 0.6B via LiteRT-LM) with deterministic rules fallback when the LLM pack is not yet downloaded.

## Revisions
- **Single-button Auto AI Fix**: Removed separate AI Fix button; auto-fix runs by default on every utterance and manual edit, preserving trailing newlines/spaces.
- **Wake-word gated voice commands (`Flow, ...`)**: All spoken action and formatting commands require the `"Flow"` / `"Hey Flow"` prefix to eliminate false positives during dictation; live partials are suppressed while speaking a command, and an undo stack lets `"Flow, undo"` reverse any text edit.
- **UI actions via Accessibility**: `"Flow, send this"` clicks the active app's visible Send/Submit button first and falls back to `ACTION_IME_ENTER` (API 30+); `"Flow, search"` tries `ACTION_IME_ENTER` first.
- **Expanded implicit formatting**: `SmartFormatter` auto-formats spoken emails, inline `Step 1/2/3` lists, colon- and phrase-introduced inline lists (`such as`, `including`, `action items:`), enumerated options, `For example` parallel lists, and topic-shift paragraphs.
- **Spoken number conversion**: `SmartFormatter` converts compound/double-digit spoken numbers (`"thirty-two"` -> `"32"`), decimals, percentages, currency, and clock times via `SpokenFormats` + `formatSpokenNumbers`.
- **Auto Listen on focus**: Optional mode toggled by double-tapping the pill, tapping the notification strip button, or Settings; automatically starts listening on non-password input focus and stops after leaving the field.
- **3-Layer Near-Field Speaker Isolation**: (1) `AudioCapture` disables AGC and uses `VOICE_COMMUNICATION` beamforming + `NearFieldGate` adaptive distance gate for local Parakeet; (2) `ContinuousSpeechSession` gates Google Voice utterances by peak RMS dB; (3) `VoiceprintVerifier` (sherpa-onnx NeMo SpeakerNet, 23 MB optional download) enrolls the user's voice in 4s and rejects non-enrolled speakers before transcription.
- **Protected System Window Overlay Detach**: `FloatingPillService` fully detaches its `TYPE_APPLICATION_OVERLAY` window when hidden, when Settings/SystemUI/Permission/Installer screens are active, or while launching permission flows, and persists `pillUserStopped` so Accessibility never resurrects a user-stopped pill.
- **First-Run Setup Wizard & Unified Offline AI Bundle**: 3-step onboarding (`SetupWizardScreen`) lets users start downloading Voice + Text AI together under a single WorkManager-backed progress bar (`PrivateModeDownloads` + `ModelDownloadService.observeDownloads` + expedited work) while granting permissions, with a Skip option and clean `.part` discard on cancel and IO-thread delete + engine release on removal.
