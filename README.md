# Helper AI

A personal voice assistant for Android, written in **Java + XML** and built for Zambian mobile networks.
It talks, listens (online or fully offline), and can drive the phone's USSD menus (mobile money, bank
transfers, bundles) **with you in control**: it reads the real screens, checks them, and you enter your own PIN.

> **Status: active development, debug builds only.** Most Android-side behaviour has been tested on a single
> device (TECNO Spark 20, Android 13). USSD menus differ between networks and change over time, so treat every
> flow as experimental and always read the confirmation screens yourself.

## What it does

| Area | What works today |
|---|---|
| Voice | Spoken greeting, hands-free conversation mode, audio focus, text-to-speech check, streaming replies |
| Speech input | Offline recognition with Vosk (optional model pack), Android on-device recogniser, online fallback |
| Chat AI | Any OpenAI-compatible endpoint (free tiers supported); you supply the key in Settings |
| Local intelligence | Every message is classified on-device first. Money and phone-service requests never go to the chat AI |
| Mobile money | Send, withdraw and balance flows driven through an Accessibility service, with recipient/amount verification |
| Bank transfers | Natural-language bank recognition (aliases, spelling slips) and a live-menu driven transfer flow |
| USSD Intelligence | Learns USSD menus from real screens into a local SQLite database, detects menu changes, stores menus you open by hand |
| Safety | PIN is never read, stored, spoken or sent anywhere. The final approval is always yours |

## How a message flows

```
voice / text
   -> mobile-money flow (active conversation, send / withdraw / balance / bank)
   -> USSD browse (read-only: "show me the data packages")
   -> local commands (time, battery, open app, ...)
   -> local intelligence (intent + entities, speech-slip correction, transaction context)
        |-- money / bank / USSD intents ........ handled on-device, never sent to the chat AI
        |-- unfinished transaction ............. asks only for what is missing
        '-- general question ................... chat AI (grounded: it cannot pretend to act on the phone)
```

The local model **only understands**. The transaction engine **decides and validates**. The Accessibility
service **executes**. A model can never produce a USSD string, see a PIN, or skip the confirmation step.

## Safety rules (non-negotiable)

- Never reads, stores or transmits a mobile-money PIN; messages that look like a PIN are blocked locally.
- Never submits a confirmation or approves a payment on your behalf.
- Verifies recipient name, amount and fee on the live screen before asking you to proceed.
- Stops when a screen is unexpected, unreadable or does not match what you asked for.
- USSD learning types only menu numbers and stops at the first prompt, PIN or confirmation screen.
- Sensitive screens (confirmations, results, PIN prompts) are stored only as a type, never their text.
- Menu numbers are never hardcoded: options are matched by their live labels.

## Project layout

```
app/src/main/java/com/silungwe/helperai/
  assistant/   message routing (AssistantEngine, local commands, guards)
  intel/       local intelligence: classifier, router, bank/network/amount resolvers, model seam
  momo/        mobile-money flows, providers, Accessibility automation service
  ussd/        USSD Intelligence: database, learning, live reader, navigation, UI
  voice/       speech recognition engines, text-to-speech, audio focus
  offline/     offline speech pack manager (resumable download / import)
  ai/          OpenAI-compatible chat service
```

## Build

CI is the primary build path: pushing to `main` runs the unit tests and builds a debug APK
(`.github/workflows/build-apk.yml`: Gradle 8.7, AGP 8.5.2, JDK 17).

Locally with Android Studio or the Android SDK:

```
gradle testDebugUnitTest assembleDebug
```

Requirements: minSdk 26, targetSdk 34, arm64-v8a only (keeps the APK small).

## Tests

Pure-Java unit tests cover menu parsing, change detection, navigation, speech correction, bank and network
recognition, transaction context, PIN blocking and model-output validation. They use simulated screens only:
**no real transactions are ever made in tests**, and simulated results say nothing about real operator behaviour.
Anything touching the phone (telephony, Accessibility, SQLite) needs on-device testing.

## Permissions

`RECORD_AUDIO` (voice), `CALL_PHONE` and `READ_PHONE_STATE` (USSD and SIM selection), `READ_CONTACTS`
(contact lookup), network state/internet (chat AI, downloads), and two Accessibility services
(mobile-money automation, and a read-only USSD screen reader). Each is requested with an explanation.

## Known limitations

- Debug builds only; behaviour verified mainly on one device.
- Network prefixes (Airtel 097/077, MTN 096/076, Zamtel 095/075, ...) are only a *prediction*; the network you say always wins.
- Bank-name recognition is a configurable list, not the list of banks a network actually offers; the live menu decides.
- A small on-device language model is designed for (strict JSON validation is in place) but not yet bundled or enabled.
- Fictional/simulation mode, e-wallet and airtime-by-voice flows are not finished.
- Some phones refuse app-initiated USSD requests; the app then uses the dialer plus the Accessibility service.

## Disclaimer

Helper AI is an independent project and is **not affiliated with or endorsed by** Airtel, MTN, Zamtel or any bank.
It automates screens you could use yourself; you remain responsible for every transaction. Use at your own risk.

## Contributing & licence

Never commit keystores, passwords, API keys or tokens. No licence has been chosen yet, so all rights are
reserved until one is added.
