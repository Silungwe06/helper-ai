# Helper AI architecture (v0.8.5)

Android, Java + XML, minSdk 26, package `com.silungwe.helperai`. Voice in/out, cloud chat model, and a LOCAL rules layer that handles phone actions (money, USSD) so the chat model never performs or pretends to perform them.

## 1. Request path (what happens to every message)

```
mic (SystemRecognitionEngine, top-5 alternatives) or typed text
        |
   MainActivity -> ConversationManager (history, sanitised: PIN-looking text is hidden)
        |
   AssistantEngine.process(input, history)         <-- single entry point
        |
   1. MobileMoneyManager.tryHandle        send / withdraw (cash out) / balance, stateful dialogue
   2. UssdBrowseManager.tryHandle         add-service, bundle/package/minutes/offer browse, menu follow-ups
   3. CommandProcessor.tryHandle          time, battery, open app, UssdVoiceHandler (learn / show menu)
   4. Cloud AI (OpenAiCompatibleService)  chat only; system prompt forbids claiming USSD/money actions
```
Order matters: stateful local handlers come first so a reply like "1", "yes" or "back" is never sent to the cloud model. Guards that stop the model faking actions: `MobileMoneyManager.staleFollowUp` (bare yes/try again after a request ended), `UssdBrowseManager.followUp` (no menu open + USSD-sounding action), system-prompt rule.

## 2. Packages

| Package | Role | Android-free (unit tested)? |
|---|---|---|
| `assistant` | `AssistantEngine` (router), `CommandProcessor` (device commands), `AssistantResponse` (reply / launch intent / permission request / spoken text) | no |
| `ai` | `OpenAiCompatibleService` (Gemini etc. through an OpenAI-compatible API, provider chain, system prompt) | no |
| `voice` | speech recognition (system + Vosk), TTS, audio focus, recogniser alternatives | partly |
| `momo` | money flows: intent parsing, contact resolving, per-network providers, state machine, USSD automation | parsers/guards/providers yes |
| `ussd` | USSD Intelligence: SQLite menu store, learning, browse, navigation, live reader | `ussd/core` yes |
| `ussd/core` | pure Java rules: `UssdMenuParser`, `UssdBrowseLogic` (topic + what to follow), `UssdFollowUp` (follow-up grammar), `UssdServiceCommand` (add service), `UssdSecurityManager` (blocked/sensitive labels), `UssdNavigationPlanner` (code building), `UssdChangeDetector`, `UssdReplyClassifier` | yes |
| `ui`, `settings`, `permissions`, `conversation`, `offline`, `util` | screens, prefs, runtime permissions, history store, offline voice pack, `CrashLogger` | no |

## 3. Mobile money (`momo`)

- `TransactionIntentParser` turns speech into an intent (send/withdraw/balance, amount, name or number, network). `SpeechFixer` repairs known mis-hearings; `ContactResolver` fuzzy-matches names with the recogniser's alternatives and always confirms non-exact matches.
- `MobileMoneyManager` is the dialogue + flow controller (stages: collect recipient, contact choice, network, confirm, USSD running, await PIN/final). `TransactionStateManager` refuses the AWAITING_USER_PIN state unless recipient, amount and network were verified.
- `MobileMoneyProvider` per network (`AirtelMoneyProvider` implemented; MTN/Zamtel stubs). A provider is a pure function `(FlowContext, UssdScreen) -> UssdAction`, matching menu options by LABEL not digit (`send money`, `get cash`, `airtel agent`...).
- `momo.UssdSessionManager` dials `*115#` (ACTION_CALL on the right SIM). `UssdAutomationService` (accessibility, limited to phone/telecom packages) reads the dialog, asks the manager what to do, types into the input and presses Send. A watchdog re-reads the window after each send in case Android drops an event. It halts when the PIN prompt appears: **the app never types, reads, stores or sends a PIN**; a failed step cancels the dialog; no auto-retry once an amount was typed; step and PIN-stage timers.

## 4. USSD Intelligence (`ussd`)

- Storage: `UssdDatabase` (SQLite `ussd.db`): operators, services (entry code only), menu_nodes, menu_options, raw_responses, versions, nav_history, failed_attempts. Built-in services are re-inserted if missing on every open (Airtel Money `*115#`, Ikali Data and Voice `*117#`). Menus are never hard-coded; they are learned or read live.
- Transport: `ussd.UssdSessionManager.send` tries `TelephonyManager.sendUssdRequest`; on failure/error text it falls back once to dialling the code and reading the pop-up with `UssdAccessibilityService` (read-only; presses BACK only on a pop-up the app itself dialled).
- Multi-level navigation: `UssdSessionManager.open(sub, entryCode, path)` dials the entry code ONCE and, through `UssdAccessibilityService`, types one menu number per screen. Before each number `core/UssdStepGuard` checks the screen is a plain readable menu and the option is not a transaction/purchase/product/PIN item; otherwise it stops and closes the pop-up. Shortcut codes (`*117*1#`) are only a fallback and a repeated screen is detected as "shortcut ignored" and never stored. This is the one place the reader types (menu numbers only; never amounts, phone numbers or PINs).
- `UssdBrowseManager` (the conversational part):
  - Topic: `UssdBrowseLogic.parseTopic` maps bundle/package/pack/data/minutes/voice/offers/promos/Ikali/Soche wording to a topic with label keywords. Balance, usage, loan, send, airtime, timers, "call mom" are excluded.
  - Routing: bundle topics use only the bundle service (`*117#`), never Airtel Money.
  - Navigation: reads the menu, follows the label that best matches the topic (max 3 levels), never a product/price-looking or transaction label, stops at products. If unsure at the root it shows the real root menu.
  - Context: remembers the last real menu 15 minutes. `UssdFollowUp` understands number, option name, show options, back, stop, open dialer. Safe options are opened by dialling the shortcut code and reporting the real screen; product/transaction options are not selected: the app offers ACTION_DIAL with the prepared code, the user presses call and enters any PIN.
  - Add services by chat or voice: "add USSD service <name> code *123#" (`UssdServiceCommand`).
- `UssdLearningEngine` / `UssdNavigationEngine` / `UssdLiveMonitor` / `UssdActivity`: read-only discovery (skips send/pay/loan/PIN labels), stored-path navigation, live recognition of menus you open yourself, and the management screen.

## 5. Safety rules (enforced in code, not only in prompts)
1. PIN: never read, typed, stored, logged or sent. Input/password nodes are skipped by the reader; automation halts at the PIN screen.
2. Browsing is read-only: no selecting products, prices, send/transfer/withdraw/pay/loan/confirm labels; no answering prompts.
3. Purchases and money moves finish only through the user's own tap and PIN (dialer or the provider's own screen).
4. Recipient and amount are verified against the provider's screen before the PIN stage.
5. The cloud model is told it cannot perform actions, and deterministic app replies handle follow-ups after local flows.

## 6. Known weak points / review list
- No single intent router: three handlers each parse text (`TransactionIntentParser`, `UssdBrowseLogic`/`UssdFollowUp`, `CommandProcessor`). Proposal: one pure `LocalIntentRouter` returning typed intents (MONEY_*, USSD_BROWSE, USSD_FOLLOWUP, ADD_SERVICE, DEVICE_COMMAND, CHAT) with one test table of example phrases, so ordering and overlaps are visible in one file.
- Two USSD session managers (`momo.` and `ussd.`) and two accessibility services; planned unification.
- App-initiated USSD sometimes returns "Airtel Message Invalid(empty) response" while manual dialling works (cause not confirmed). Shortcut codes such as `*117*3#` are untested on the Airtel SIM.
- Accessibility services can be switched off by Android after an error or by OEM battery managers; the app now catches errors and shows the real state, but cannot force it on.
- Everything Android-side is untested on a device from the build sandbox; only `ussd/core` and `momo` parsers/providers have unit tests (45 core tests).
