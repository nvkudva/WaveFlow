# WaveFlow Competitive Research & Feature Roadmap

A deep-dive analysis of **Wispr Flow** and leading AI voice-dictation competitors across Android, iOS, and Desktop (**Superwhisper**, **Aqua Voice**, **Willow Voice**, **Spokenly**, **VoiceInk**, **Monologue**, **FUTO Voice Input**), focused on high-impact features WaveFlow does not yet have: **correction & formatting**, **noise reduction**, **battery/CPU/RAM idle optimization**, and **power-user workflows**.

---

## 1. Competitive Landscape Summary

| App | Platforms | Core Architecture | Standout Strengths |
| :--- | :--- | :--- | :--- |
| **Wispr Flow** | macOS, Win, iOS, Android | Cloud-first ASR + LLM | Invisible system-wide flow, tone matching, snippets, whisper mode, IDE extensions (Cursor/Windsurf) |
| **Superwhisper** | macOS, Win, iOS | Local-first (Whisper/Parakeet + local/cloud LLM) | Fully offline, **Super Mode** (reads active screen/selection), custom prompt Modes, whisper-friendly gain |
| **Aqua Voice** | macOS, Win | Cloud-first (Avalon ASR) | Ultra-low latency (~365ms), **Voice Edit Mode** ("make this title case", "make it shorter"), technical dictionary |
| **Willow Voice** | macOS, Win | Local storage + LLM | Generative voice shortcuts (short prompt → full paragraph), 100+ languages auto-detect |
| **Spokenly** | Android, iOS, Desktop, Chrome | Hybrid (Local Whisper/Parakeet + BYOK cloud) | Floating Android overlay + Accessibility, surrounding-text cursor context, BYOK API keys |
| **VoiceInk** | macOS (open source) | Local + BYOK cloud | Per-app custom profiles/modes, hybrid local/cloud toggle, power-user prompt tuning |
| **Monologue** | macOS, iOS, watchOS | Apple ecosystem | Combines quick dictation + long-form voice notes + bot-free meeting notes |
| **FUTO Voice Input** | Android (open source) | 100% local on-device | Strict zero-network privacy, lightweight local Whisper/ASR models, hardware-friendly execution |

---

## 2. Gaps & High-Value Opportunities for WaveFlow

### A. Correction, Formatting & Context Intelligence

1. **Voice Edit Mode (Spoken Editing Commands — Aqua Voice / Wispr Flow)**
   - **What competitors do:** Speak an instruction to transform the last dictated sentence or currently selected text (e.g., *"Make that shorter"*, *"Make this more formal"*, *"Turn that into bullet points"*, *"Translate to Spanish"*).
   - **How to build in WaveFlow:** Detect command prefixes (`"make that..."`, `"rewrite as..."`, `"summarize..."`) or add a long-press / quick-action on the AI Fix button that runs a targeted local Qwen 3 edit prompt over the current selection or last committed span.

2. **Voice Snippets / Text Expansion (Wispr Flow / Superwhisper)**
   - **What competitors do:** Say a short trigger phrase like *"my calendar link"* or *"my email"* and it expands instantly into `https://cal.com/vijay` or `vijay@domain.com`.
   - **How to build in WaveFlow:** Extend `PersonalDictionary` with a dedicated Snippets table (`trigger phrase -> multi-line expansion`) evaluated deterministically before LLM refinement (zero latency, 100% reliable).

3. **Screen & Surrounding-Text Context Awareness (Superwhisper Super Mode / Spokenly)**
   - **What competitors do:** Read text immediately before/after the cursor (and optionally visible screen text, like the message you're replying to in WhatsApp or an email thread in Gmail) so the AI spells the other person's name right and matches the conversation's tone.
   - **How to build in WaveFlow:** `WaveFlowAccessibilityService` already has `rootInActiveWindow` — optionally extract proper nouns/names from visible screen nodes (in-memory only, never logged) and pass the last ~120 chars before the cursor into the local Qwen 3 prompt.

4. **Custom Modes / Per-App Prompts (Superwhisper / VoiceInk)**
   - **What competitors do:** Let users define or pick modes (`Casual Chat`, `Formal Email`, `Developer / Code`, `Raw Verbatim`) with custom rules or LLM prompts, auto-switched by foreground app package.
   - **How to build in WaveFlow:** Upgrade `AppTone` from fixed rules into user-editable per-app profiles (including a **Code Mode** for Termux/GitHub/IDEs that formats `camelCase`, `snake_case`, and backticks).

5. **Multilingual & Code-Switching (Wispr Flow / Willow Voice)**
   - **What competitors do:** Seamlessly dictate in English + Hindi (Hinglish) or 100+ languages without manually switching language packs.
   - **How to build in WaveFlow:** Add Parakeet TDT v3 (multilingual) or Whisper Tiny/Base multilingual pack to `ModelCatalog`, and pass locale preferences to `SpeechRecognizer`.

---

### B. Audio Quality & Noise Reduction

6. **Hardware Noise Suppression + Automatic Gain Control (Whisper Mode)**
   - **What competitors do:** Wispr Flow and Superwhisper handle whispering in quiet rooms (late night, library) AND noisy cafes/streets without dropping words.
   - **How to build in WaveFlow:** Attach Android's built-in hardware DSP effects directly to `AudioCapture`'s `audioSessionId`:
     - `android.media.audiofx.NoiseSuppressor` (strips background hum, fans, traffic at near-zero CPU cost via DSP).
     - `android.media.audiofx.AutomaticGainControl` (boosts quiet whispers automatically without clipping loud speech).
     - `android.media.audiofx.AcousticEchoCanceler` (prevents media/speaker playback from bleeding into dictation).

7. **Neural Noise Suppression + Silero VAD Pre-Filter (Krisp / DeepFilterNet style)**
   - **What competitors do:** Filter out background voices, wind, and cafe chatter using a tiny neural denoiser before ASR, and gate audio with a fast Voice Activity Detector (VAD) so ASR never wastes CPU transcribing silence or background noise.
   - **How to build in WaveFlow:** `sherpa-onnx` already ships with **Silero VAD** (~1.8 MB ONNX) and **GTCRN speech enhancement**! Adding Silero VAD in front of Parakeet both slashes Word Error Rate (WER) in noisy rooms AND prevents false triggers/hallucinations during silence.

8. **Bluetooth Earbuds / Audio Ducking & Haptic Cues**
   - **What competitors do:** Automatically pause or duck music/podcasts while dictating, route cleanly through Bluetooth SCO/BLE earbuds, and give subtle haptic taps when listening starts, commits, or stops (so you don't have to stare at the screen).
   - **How to build in WaveFlow:** Use `AudioFocusRequest` with `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, Bluetooth SCO routing check, and crisp `VibrationEffect.EFFECT_TICK` / `EFFECT_CLICK` haptics on mic start/stop/fix.

---

### C. Battery, CPU & RAM Idle Optimization (Zero Drain When Idle)

9. **True Zero-CPU Idle Overlay (Auto-Hide When No Input Field Is Focused)**
   - **What competitors do:** Avoid keeping animations, accessibility polling, or heavy views active when the user is watching videos, gaming, or reading.
   - **How to build in WaveFlow:**
     - Add an **Auto-Show Only on Text Fields** mode: `WaveFlowAccessibilityService` hides `FloatingPillView` (`View.GONE`) when no editable node is focused and fades it back in only when a text box opens.
     - Already zero animation ticks when idle (`FloatingPillView.ticker` stops completely in `IDLE`), and remove any unnecessary accessibility event types when not actively editing.

10. **Aggressive Idle Model Unload & Screen-Off Cleanup**
    - **What competitors do:** Local ASR (Parakeet ~480 MB) and local LLM (Qwen 3 ~500 MB) are heavy in RAM and trigger Android's Low Memory Killer if held forever.
    - **How to build in WaveFlow:**
      - Register a `BroadcastReceiver` for `ACTION_SCREEN_OFF` and `ComponentCallbacks2.onTrimMemory(TRIM_MEMORY_UI_HIDDEN / RUNNING_LOW)` to immediately release Parakeet and unbind `:llm` (`LlmRefinerService`), dropping idle RAM to <35 MB and CPU to 0%.
      - Add a configurable idle unload timeout (default 2 minutes after last dictation).

11. **Smart Auto-Sleep for Continuous Listening**
    - **What competitors do:** If the user forgets to turn off continuous listening, leaving the mic hot drains battery fast and heats the phone.
    - **How to build in WaveFlow:** Auto-pause continuous listening after configurable extended silence (e.g., 20–30 seconds with zero speech detected by Silero VAD), with a gentle haptic pulse and status toast (`Paused — tap mic to resume`).

12. **Battery-Aware / Thermal-Aware Model Tiering & NPU/GPU Acceleration**
    - **What competitors do:** Scale compute down when the phone gets warm or battery drops below 20% (Spokenly / Superwhisper).
    - **How to build in WaveFlow:**
      - Check `PowerManager.isPowerSaveMode` and `PowerManager.currentThermalStatus`: when thermal throttling or Battery Saver is active, automatically fall back to deterministic rules + system on-device recognizer instead of running Qwen 3 on CPU.
      - Enable LiteRT-LM **GPU / NPU backend** (with automatic CPU fallback) when supported by the Snapdragon/Tensor SoC — 3–5× faster refinement with far lower battery draw per token.

13. **Zero-Wakeup Accessibility Filtering**
    - **What competitors do:** Prevent AccessibilityService from waking the CPU on every scroll/frame in every app.
    - **How to build in WaveFlow:** Keep `accessibilityEventTypes` strictly limited to focus/text/selection events (never `typeWindowContentChanged` or `typeViewScrolled`), increase `notificationTimeout` to `100ms`, and short-circuit immediately when both Mic and AI Fix are OFF.

---

## 3. Recommended Implementation Priority for WaveFlow

| Priority | Feature | Impact | Effort |
| :--- | :--- | :--- | :--- |
| **P0 (Quick Wins)** | Hardware `NoiseSuppressor` + `AutomaticGainControl` (Whisper Mode) in `AudioCapture` | High | Small |
| **P0 (Quick Wins)** | Screen-off / idle model unload + auto-sleep after 30s silence + Accessibility idle short-circuit | High (Battery) | Small |
| **P0 (Quick Wins)** | Auto-hide floating pill when no text field is focused (toggleable) + haptic cues | High (UX + Battery) | Small |
| **P1 (Power Features)** | Voice Snippets (`"my calendar link"` → URL) + Voice Edit Mode (`"make that shorter"`) | High | Medium |
| **P1 (Power Features)** | Silero VAD pre-filter via `sherpa-onnx` (cuts noise hallucinations & CPU) | High | Medium |
| **P1 (Power Features)** | Thermal & Battery Saver auto-fallback + LiteRT-LM GPU backend option | Medium-High | Medium |
| **P2 (Advanced)** | Screen-context name extraction (Super Mode) + Per-app custom modes (including Code Mode) | High | Medium-Large |
| **P2 (Advanced)** | Multilingual / Hinglish support (Parakeet v3 / Whisper multilingual) + Optional BYOK Cloud fallback | Medium | Large |
