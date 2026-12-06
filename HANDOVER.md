# Helper AI – handover (v0.3.0)

Package `com.silungwe.helperai` · Java + XML · minSdk 26 / targetSdk 34 · arm64-v8a only · built only via GitHub Actions
(no local SDK/Gradle; sandbox cannot reach Maven or Hugging Face). Target: TECNO Spark 20 (Android 13).

## Status
- M1 (talks) and M2 (offline speech) are built, CI green, APK manifest verified. **Nothing is tested on the phone yet.**
- M3 (offline LLM via llama.cpp, branch `feature/local-llm`) NOT started.
- Latest green build: commit f51eae2 (run 47641014901). APK: releases/tag/latest-debug (login required).

## Architecture (app/src/main/java/com/silungwe/helperai)
- `MainActivity` – UI + conversation flow: greeting (once per process), hands-free loop (relisten after speech;
  ends on stop/goodbye/silence/backgrounding/mic tap; max 2 error retries), audio focus via `setState`, TTS-missing banner, Voice check.
- `voice/VoiceRecognitionManager` – facade; picks engine: Vosk (if pack installed) → Android on-device (API 31+) → online.
  An engine reporting UNAVAILABLE is skipped until `resetEngines()`.
- `voice/RecognitionEngine`, `SystemRecognitionEngine`, `VoskRecognitionEngine` (own AudioRecord loop, 16 kHz, partials streamed,
  7 s no-speech timeout, 20 s cap, shared lazily-loaded Model, unloaded in onTrimMemory).
- `voice/SpeechOutputManager` (TTS, prefers an offline voice, `describeVoice()`, `reinit()`), `voice/AudioFocusHelper`.
- `offline/OfflinePackManager` (resumable HTTPS download to `.part`, SAF import, zip-slip-safe unzip, installs to
  `files/vosk-model`), `offline/OfflinePackDialog`. Opened from Settings → "Offline speech pack".
- `assistant/*`, `ai/*` (OpenAI-compatible cloud), `settings/AssistantSettings` (hands-free persisted), `conversation/*`.

## Known gaps / untested
- Vosk model SHA-256 is NOT verified: `OfflinePackManager.MODEL_SHA256` is empty (hash unknown from the sandbox). Fill it in
  (CI can `curl` the zip and print `sha256sum`), then verification is automatic. Installed hash is shown in the dialog.
- Vosk jna@aar + vosk-android 0.3.47 resolved fine in CI. Runtime behaviour (model load time, accuracy, mic loop) unverified.
- On-device recognizer language-pack errors fall back to online; online recognizer still needs internet.
- Offline TTS depends on installed voice data; Voice check reports "Works offline: yes/no".
- Greeting text hard-codes the name "Silu" (strings.xml).
- Debug-signed APK only. API key stored in plain SharedPreferences.

## CI
Push to `main` builds `app-debug.apk`, uploads artifact and refreshes pre-release `latest-debug` only after a green build.
Errors appear as check-run annotations. Verify the manifest inside the APK each time (androguard; silence with
`from loguru import logger; logger.remove()`).

## Next priorities
1. Install v0.3.0 on the phone and test: greeting, hands-free, Voice check, pack download/import, offline dictation (airplane mode).
2. Milestone 3: `LocalLlmService implements AIService` (llama.cpp pinned tag via JNI, arm64 only, NDK pinned in workflow,
   Qwen2.5-0.5B Q4_K_M GGUF sideloaded/downloaded via the same pack manager, sentence-by-sentence TTS, AI mode Auto/Cloud/Offline,
   tokens/sec in diagnostics). Fallback: MediaPipe LLM Inference.
3. Encrypted key storage; wake word / foreground service.

## Prompt for next session
"Continue HELPER AI (github.com/Silungwe06/helper-ai, Java+XML Android, package com.silungwe.helperai). Read HANDOVER.md, inspect the code,
then start Milestone 3 on branch feature/local-llm as described there. No local SDK; CI is the only build path; verify the APK manifest
after every build; never put tokens in URLs or output; ask me for a NEW fine-grained token (Contents+Actions+Workflows) limited to the repo."
