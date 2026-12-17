# AYRA AI (Android — Jetpack Compose)

- **Application ID / Package**: `com.aistudio.ayraai.k7m2px` (`namespace = "com.example"`)
- **Min / Target / Compile SDK**: `24` / `36` / `36`
- **Firebase**: Realtime Database (`earn-money-e8092`, `app/google-services.json` + `database.rules.json`)

## Architecture Overview
- **Voice Engine (`com.example.voice`)**:
  - `VoiceEngine` manages Android `SpeechRecognizer`, `TextToSpeech` fallback, Cartesia SSE/Bytes streaming TTS (`CartesiaTtsClient`), ElevenLabs streaming TTS (`ElevenLabsTtsClient`), audio focus handling, and barge-in cancellation.
  - `SharedMicSessionController` arbitrates exclusive microphone ownership between `SPEECH_RECOGNIZER`, `AMBIENT_WAKE`, `VOICE_MESSAGE_RECORDER`, and `VOICE_CLONE_RECORDER`.
  - `AmbientWakeAudioEngine` monitors ambient audio RMS and wake phrases (`"Hey Ayra"` / `"Ayra"`), releasing mic cleanly before recognition.
  - `LiveTranscriptProcessor` normalizes noisy Bengali, Banglish, and English STT hypotheses while preserving valid Bengali reduplicated words.
- **Session & Multi-AI Routing (`com.example.session`, `com.example.ai`)**:
  - `AssistantCoordinator` orchestrates continuous voice turns, transient error recovery with backoff/circuit breaker, streaming replies, and device actions.
  - `AIEngine` + `DualAiArbitrationController` support Gemini, Groq, OpenRouter (Primary/Backup arbitration), AIMLAPI, OpenAI, Z.AI, and Optional custom OpenAI-compatible providers.
  - `SettingsRepository` + `ApiKeyStore` isolate multi-provider configuration across API Groups `1..6` and redact secrets via `SecretRedactor`.
- **Overlay, Accessibility & Device Actions (`com.example.overlay`, `com.example.accessibility`, `com.example.action`)**:
  - `FloatingOrbService` hosts a touch-draggable floating waveform overlay with persistent `FOREGROUND_SERVICE_TYPE_MICROPHONE` during active voice conversations and bounded wake-lock lifecycle management.
  - `AYRAAccessibilityService` and `ScreenEngine` support explicit-consent screen inspection and navigation actions; optional `ShizukuBridge` integrates system privilege status when available.
  - `ActionEngine`, `ReminderManager`, and `NotificationBridge` handle app launching, alarms/reminders, calls/SMS/WhatsApp disambiguation, and notification summaries.

## Known Hardware / OS Limits
- Android `SpeechRecognizer` enforces **half-duplex** microphone arbitration with TTS speaker output and OS recognizer earcon chimes on many devices; eliminating first-syllable handoff latency completely would require a dedicated embedded streaming STT engine.

## Verification
- Verified locally via Gradle `:app:lintDebug` (0 errors), `:app:testDebugUnitTest` (134/134 JVM/Robolectric tests passing), and `:app:assembleDebug` (`app/build/outputs/apk/debug/app-debug.apk`).
- Physical device / Android emulator microphone-speaker runtime verification has not been executed in this headless cloud environment (`NOT TESTED`).
