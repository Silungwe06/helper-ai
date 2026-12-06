# Helper AI – handover (v0.1.0)

Package `com.silungwe.helperai` · Java + XML · minSdk 26 / targetSdk 34 · built only via GitHub Actions
(no local SDK; workflow uses `gradle/actions/setup-gradle` with Gradle 8.7, AGP 8.5.2, JDK 17).

## Architecture (app/src/main/java/com/silungwe/helperai)
- `MainActivity` – UI controller only (states: IDLE / LISTENING / THINKING / SPEAKING)
- `voice/VoiceRecognitionManager`, `voice/SpeechOutputManager` – SpeechRecognizer + TextToSpeech
- `assistant/AssistantEngine` → `CommandProcessor` (local: time, date, battery, open app, clear, help) → `ai/AIService`
- `ai/OpenAiCompatibleService` – any OpenAI-compatible endpoint; key/endpoint/model set in app Settings (never hardcoded)
- `conversation/ConversationManager`, `permissions/PermissionManager`, `settings/AssistantSettings`
- `ui/ListeningIndicatorView` (animated rings), `ui/MessageAdapter`

## CI
Push to `main` builds `app-debug.apk`, uploads artifact `HelperAI-debug-apk` and refreshes the
`latest-debug` pre-release (repo is private: download while logged in to GitHub).
On failure, errors are surfaced as annotations (readable via the check-run annotations API).

## Next
1. Verify on TECNO Spark 20 (speech recognition via Google app, TTS voice, mic permission flow).
2. Streaming AI replies + speak sentence-by-sentence. 3. Encrypted key storage. 4. Wake word / foreground service.
5. More device actions (call, SMS, alarms, flashlight) each behind explicit permission. 6. Gradle wrapper + unit tests.
