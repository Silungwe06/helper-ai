# Helper AI – handover (v0.5.0)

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


## v0.5.0 – voice-prepared mobile money (Airtel Money first)  [commit c43621d]
Package `com.silungwe.helperai.momo`. Pure-Java core (unit-tested, 32 checks passed locally with a stub runner):
TransactionIntentParser, UssdScreenParser, TransactionStateManager, TransactionConfirmationManager, OperatorClassifier, PhoneNumbers.
Android layer: ContactResolver, NetworkDetectionManager (SIM MCC/MNC 645-01/02/03, dual-SIM PhoneAccountHandle),
UssdSessionManager, UssdAutomationService (AccessibilityService), MobileMoneyManager (orchestrator, hooked into AssistantEngine first).
Providers: AirtelMoneyProvider (*115#, label-driven menu matching, NOT hard-coded digits); MtnMomoProvider/ZamtelKwachaProvider are stubs.

Safety design: state machine refuses AWAITING_USER_PIN unless recipient+amount+network verified; provider-shown name/amount/number are
checked before the PIN stage; service halts and stops reading the dialog at that point; input fields are never read; PIN-looking speech/text
is rejected and hidden from history and never reaches the AI; no automatic retries after the amount was typed.

## NOT verified (read before trusting)
- Gradle compile and `testDebugUnitTest` for the Android layer have NOT been seen passing: the sandbox cannot reach the GitHub API, so the CI result
  for c43621d is unknown. Check Actions first; fix any compile errors in the momo package.
- Never run on a phone. USSD automation on Android 13 (TECNO Spark 20) is untested: the dialog may be a different package than the
  packageNames list in res/xml/ussd_service_config.xml (Transsion/HiOS), and Android 13 greys out accessibility for sideloaded APKs
  until "Allow restricted settings" is chosen in App info.
- Airtel menu labels come from screenshots only. Use voice command "ussd log" to dump the last screens seen when a run fails.
- Permissions: READ_CONTACTS, READ_PHONE_STATE, CALL_PHONE, plus the accessibility service switched on by the user.

## Next priorities
1. Check the Actions run for c43621d; fix compile/test failures. 2. Install APK, test with a small amount to your own second number, airplane-mode off.
3. Tune packageNames/labels from the "ussd log" output. 4. MTN and Zamtel provider modules. 5. Encrypted key storage.

## Prompt for next session
"Continue HELPER AI (github.com/Silungwe06/helper-ai). Read HANDOVER.md. First confirm the GitHub Actions build for v0.5.0 is green and fix any
errors in app/src/main/java/com/silungwe/helperai/momo. Then refine the Airtel USSD flow from real 'ussd log' output. Never weaken the PIN-stop rules.
Ask me for a NEW fine-grained token limited to the repo."


## v0.6.0 – balance check, in-place updates, saved memory
**Install-over-update fixed.** CI used to sign every build with a new random debug key, so Android refused to update (signature
mismatch). Builds are now signed with a fixed key (`app/helper-ai-stable.keystore`, committed to this PRIVATE repo; debug-grade
security, not for Play Store) and `versionCode = 100 + GITHUB_RUN_NUMBER` always rises. **One last uninstall is needed** when moving
from any older build to v0.6.0 (this wipes app settings, so re-enter the API key); after that, installing over works.
Cert SHA-256: 95:B3:9F:6A:39:DB:05:79:2C:1D:24:13:4C:56:71:CD:15:17:E7:76:8C:90:CE:E2:6D:C1:A3:E4:CC:6D:F5:54.

**Balance check (Airtel).** Say "check my balance". Path from screenshots: main menu "Account/PIN" -> "Check Balance" -> PIN prompt.
Menu items are matched by label. At the PIN prompt automation only waits; the user types the PIN. Unlike payments, the service then keeps
reading ONLY a result screen with no input field (input fields are never read), and speaks/shows the balance. The balance reply is flagged
`sensitive`: kept out of AI history and out of saved memory. Files: momo/MobileMoneyManager (balanceMode, onBalanceScreen),
AirtelMoneyProvider.decideBalance, UssdScreenParser.extractBalance, TransactionIntentParser.isBalanceRequest, BalanceFlowTest.
UNTESTED on the phone: the result screen's wording, and whether the Spark 20 dialog is read by the service.

**App memory.** `conversation/ConversationStore` saves the last 40 messages (not errors, not sensitive, not hidden PIN-like text) to
`files/conversation.json`, restored on launch, cleared by "Clear saved conversation" in Settings or the "clear" command. Settings also has an
editable system prompt (empty = default) and "Things to remember about me" (max 600 chars, sent to the AI with every question).


## v0.7.0 – cash out, balance wait, fuzzy contacts, crash log
- **Crash after adding the API key: cause NOT identified** (no device log available). Added `util/CrashLogger`: any crash is saved and shown
  as a red message in the chat on the next launch (keys masked). Streaming callbacks, the AI executor and the money handler are now guarded
  so a RuntimeException is logged instead of killing the app. First thing next session: ask for that on-screen text.
- **Withdraw at an Airtel agent:** "withdraw 200 from agent 0573613848". Path from screenshots: Get Cash -> Airtel Agent -> agent code -> (agent
  name + "Enter AMOUNT") -> amount -> PIN. The agent name/number shown by Airtel is checked (number must match) and shown in the READY card.
  Bug found by tests: the screen text "CASHOUT CANNOT BE REVERSED" matched the error regex; handled in AirtelMoneyProvider.decideWithdraw.
- **Balance waits for the PIN prompt:** "please wait" style screens (no menu, no input) now WAIT instead of failing.
- **Result reading:** after the user enters the PIN, the service reads ONLY a screen with no input box and speaks/shows it (balance, send, cash out).
  This replaces the old "stop reading at the PIN screen" for payments. Results are flagged sensitive (not sent to AI, not saved).
- **Names:** `ContactResolver.fuzzyRank` (prefix, one-letter slips, Soundex). Anything other than ONE exact contact is shown as a numbered list
  (or "Did you mean X?") for the user to choose; the chosen person's other numbers are offered too. `SpeechFixer` repairs common slips
  (air tel, quacha, sand 100, "100 two Paul"). Default system prompt now tells the AI to silently correct hearing mistakes.
- UNTESTED on phone: all of the above. "Read the messages" was implemented as reading USSD result screens, NOT SMS (no SMS permission added).

## Contact-choice trap fix (after v0.7.0)
Cause: in AWAIT_CONTACT_CHOICE a reply that was not a pick returned null and the manager just repeated the question forever.
Fixed in MobileMoneyManager + new pure `ConversationGuards`: (1) a non-pick reply is searched again as a NEW name; (2) "starting with M"
lists contacts with a word starting with that letter (ContactResolver.findByLetter); (3) general questions ("How smart are you?") cancel the
money request and fall through to the normal assistant; filler words (bro, please...) are ignored; "none of them" returns to the name prompt;
any stage now drops the request after 3 unanswered replies. Not yet seen compiled in CI; MobileMoneyManager has no unit tests (needs Android).

## Heard-names + list crash fix (after 3086a09)
Name problem: recognizer heard "Port Chanda" for "Paul Chanda"; matcher required EVERY word to match so the contact was missed.
Now: (1) SystemRecognitionEngine asks for 5 guesses (EXTRA_MAX_RESULTS=5) and stores them in voice/RecognitionAlternatives;
MobileMoneyManager.nameGuesses() reduces them to names and ContactResolver.matchWithAlternatives() tries them when the first guess has no
full match; (2) Android 13+ EXTRA_BIASING_STRINGS is filled with up to 100 contact names (ContactResolver.biasNames, cached 60 s);
(3) partial matches (one solid word, e.g. surname) are shown for confirmation, but a full match always beats partials; anything found through
another guess or a partial match is never auto-selected (exact=false) so the user confirms "Did you mean...".
Crash: RecyclerView "Called attach on a child which is not detached". Changes: ui/SafeLinearLayoutManager (catches layout errors, rebuilds list),
itemAnimator=null, scrollToPosition instead of smoothScroll, restoreMemory adds silently then one reset, crash bubble capped to 700 chars.
Not seen compiled in CI. Unknown whether EXTRA_BIASING_STRINGS is honoured by the TECNO's recognizer; check with real speech.


## v0.8.0 – USSD Intelligence foundation  [commit de7fd0a, run 47808101123 green incl. unit tests]
Package `com.silungwe.helperai.ussd` (separate from `momo`; the momo flow and its accessibility service are untouched and run first for send/withdraw/balance).
Open it from Settings -> "USSD Intelligence", or by voice: "learn USSD", "show the Airtel menu", "buy airtime" (opens the screen, never dials by itself).
- `core/` (pure Java, 17 JUnit tests passed locally AND in CI; simulated responses only): UssdMenuParser, UssdChangeDetector, UssdNavigationPlanner,
  UssdSecurityManager, models. Tests: `app/src/test/.../ussd/UssdCoreTest`.
- `UssdDatabase` (SQLite `ussd.db` v1: operators, services, menu_nodes, menu_options, raw_responses, menu_versions, nav_history, failed_attempts; `onUpgrade` is the
  migration hook). Node status: UNVERIFIED -> VERIFIED (seen twice identical) -> CHANGED (live differs; old version kept in menu_versions).
- `UssdSessionManager` (TelephonyManager.sendUssdRequest, API 26+, CALL_PHONE, per-SIM via createForSubscriptionId; one request at a time; 30 s timeout).
  That API cannot continue a session, so navigation dials full shortcut codes (*115*6*1#). Whether the network honours shortcuts is UNTESTED.
- `UssdLearningEngine`: read-only BFS (depth 3, 25 requests, 3.5 s gap). Sensitive options (send/withdraw/airtime/pay/loan/financial/pin...) are saved as MANUAL and never
  opened; stops at PIN/input/confirmation/error screens; refuses unreadable roots; detects "shortcut returned the parent menu".
- `UssdNavigationEngine`: finds a stored path, re-reads the LIVE parent menu and only offers "Open dialer" if the target option still matches; sensitive targets
  only open ACTION_DIAL (user presses call and enters the PIN). Never submits anything.
- `UssdAccessibilityService` + `UssdLiveMonitor`: separate READ-ONLY service ("Helper AI USSD reader"); skips every input/password/button node; updates the DB when you open
  a known menu yourself. Providers: AirtelProvider (entry code *115# as editable seed data, unverified), MTN/Zamtel identity only (add entry codes in the UI).
- Not done: typing into USSD screens from this engine (by design), reading recipient/amount on live screens, MTN/Zamtel codes, merging with `momo.UssdSessionManager`
  (two session managers now exist; unify later), instrumented DB tests (need a device/Robolectric), DB migrations beyond v1.
- UNTESTED on a phone: everything Android-side. Check on the Spark 20: permissions prompt, SIM list, whether sendUssdRequest answers for *115#, whether shortcut codes work,
  whether the USSD pop-up package is read by the reader (same Transsion/Android 13 "Allow restricted settings" caveat as the momo service).
- Two accessibility services now exist; the user may need to enable the reader separately.

## v0.8.1 – USSD browse joins the assistant  [commit 6c85757, run 47891369807 green]
- `AssistantEngine.process` now tries `UssdBrowseManager` after the mobile-money flow and before local commands/AI.
  "Show me the data packages / bundles / plans / offers" (also "what are the Airtel data bundles") reads the LIVE USSD menu, answers in chat and aloud when it arrives.
- Read-only rules (`core/UssdBrowseLogic`, 8 tests): follows options towards the topic (max 3 levels); never follows send/transfer/withdraw/pay/loan/PIN/confirm labels;
  never follows anything that looks like a product or price (500MB, K10...); stops there and reports. Never answers prompts. Buy/balance/usage phrasing is NOT handled here.
- Uses the SIM's operator (or the one named). Tries up to 3 services of that operator. Live menus are saved into the learned DB too.
- Needs: CALL_PHONE granted (via USSD Intelligence screen), a service whose code actually reaches the bundles menu. Airtel Money (*115#) may NOT list data bundles:
  if not found it says so and asks the user to Add service with the code they dial for bundles. No bundle codes are hardcoded.
- UNTESTED on a phone. 25 core tests pass locally and in CI. Unknown: does the network honour shortcut codes, and does a momo automation session running at the same time clash with sendUssdRequest.
- Next: unify momo.UssdSessionManager with ussd.UssdSessionManager; let momo flows reuse learned paths; "buy bundle" flow (user-confirmed, PIN by user) only after real-device testing.

## v0.8.2 – USSD "network rejected the request (code -1)" fix
Screenshots (Spark 20, Airtel): learning `*115#` failed every time with code -1 and sometimes with an ERROR "reply"; "show me the data bundle menu" failed the same way.
Cause (probable, NOT confirmed on the phone): TelephonyManager.sendUssdRequest is refused by this phone/network combination (code -1 = generic failure) or returns the system's
"Connection problem or invalid MMI code" text as if it were an answer. There was no fallback and the real text was never shown.
Changes: `UssdSessionManager.send` now tries the API first, then on failure OR error-text reply falls back ONCE to dialling the code normally (ACTION_CALL on the chosen SIM's
PhoneAccountHandle; refuses on dual-SIM if the SIM can't be identified) and reads the pop-up with the read-only `UssdAccessibilityService`, which hands the text over
(`deliverFromReader`) and presses BACK to close it. It only does this for a request the app itself dialled; pop-ups you open yourself are untouched. Needs: CALL_PHONE and
"Helper AI USSD reader" enabled (with the Android 13 "Allow restricted settings" step). New pure `core/UssdReplyClassifier` (6 tests): placeholder detection ("USSD code running..."),
error-reply detection, safe excerpt (ERROR replies only; never balances/PIN/recipient screens), wording helpers.
Messages: unreadable-root failure now quotes what the network said; browse failures no longer print ".." and explain transport trouble (SIM, reader, open session) instead of
suggesting a bundle code; live status says "an error screen" not "a ERROR screen".
UNTESTED on a phone. If it still fails: read the new "The network said: ..." text in the failure message and send it. Also check the Airtel SIM is selected in USSD Intelligence,
no other USSD session is open (wait ~1 min), and the reader service is on. Core tests: 31 pass locally (UssdCoreTest 17, UssdBrowseLogicTest 8, new 6).

## v0.8.3 – Gemini no longer fakes USSD/money actions; Ikali service; reader stays alive
Screenshots: after a real USSD browse, "I want all network soche" / "1" went to Gemini, which invented menus, prices and "I've selected...". After a money request timed out, "Cancel and try again" / "Yes" went to Gemini, which said it had restarted a cash-out. Nothing was dialled in either case.
Cause: only fresh "show me the data packages" requests and live money stages were handled by the app; every follow-up fell through to the chat model.
- `UssdBrowseManager` now remembers the last REAL menu for 15 min (kept 2 h to say "that menu closed"). Follow-ups (pure `core/UssdFollowUp`, 5 tests): number ("1", "option 3", "the second one"), option name ("I want all network soche"), "show me the options", "back", "stop", "open the dialer".
  Safe options are opened by really dialling the shortcut code (read-only) and the real screen is reported. Product/price/transaction-looking options are NOT selected: the app offers ACTION_DIAL with the prepared code; the user presses call and enters any PIN themselves (`Done.onDial` -> `AssistantResponse.launch`).
  Chat questions end the menu session and go to the AI. With no menu open, "I want ... soche" gets a plain "nothing is open, nothing selected" reply.
- `MobileMoneyManager.staleFollowUp`: a bare yes/no/cancel/try again within 30 min of a request ending is answered by the app ("nothing in progress, nothing sent, check SMS/balance, I never retry"), never by the AI.
- System prompt guard in `OpenAiCompatibleService`: the AI is told it cannot dial/select/buy/send and must not invent menus or prices.
- Ikali Data and Voice: seeded for Airtel as `*117#` (Airtel's page: dial *117#, option 1). `UssdDatabase.onOpen` inserts missing built-in services on existing installs. Add more by chat/voice: "add USSD service <name> code *123#" (spoken "star one two three hash" works; `core/UssdServiceCommand`, 4 tests). Only the entry code is stored.
- "USSD permission keeps turning off" = the accessibility reader. Android switches a service off when an exception escapes it, and OEM battery managers (HiOS) stop it. Both service classes now catch everything in the event/read paths and log to CrashLogger; the USSD screen says ON / OFF (switched off in settings) / Enabled but not running; the enable dialog has a Battery settings button. Also: every sideloaded update can reset it, so re-check after installing. On TECNO: allow auto-start, set battery to No restrictions, lock the app in Recents.
UNTESTED on a phone. Core tests: 40 pass locally (UssdCoreTest 17, BrowseLogic 8, ReplyClassifier 6, FollowUp 5, ServiceCommand 4). Unknown: whether *117# shortcuts (*117*3#) are honoured by dial/API, and the "Airtel Message Invalid(empty) response" for app-initiated requests.

## v0.8.4 – bundle routing to *117#, withdraw watchdog, ARCHITECTURE.md
- `UssdBrowseLogic.parseTopic` now covers bundles, packages/packs, data, internet, minutes, voice, offers, promos, Ikali, Soche (weak words like minutes/voice/data need a companion word; timers, "call mom", balance/usage/loan/airtime/send are excluded). "Buy/want/get" wording is allowed but only ever reads the menu and says so.
- Bundle topics use ONLY the `*117#` service (Airtel Money `*115#` is skipped; it produced the ERROR noise). Keywords: Ikali offers -> "Ikali - Data and Voice"; minutes/voice -> same; data packages -> "Data Packs"; Soche -> "Airtel SoChe Pack". If unsure it shows the real root menu and waits for a number/name. Test table: `UssdBundleRoutingTest` uses the real root menu from the phone.
- Withdraw: the amount-screen logic was already correct (the exact screenshot text parses to ERROR+input+agent name and is accepted in W_AMOUNT). Suspected cause of "number typed, amount not": Android dropped the window event for the amount screen. `UssdAutomationService` now has a watchdog that re-reads the window every 1.2 s (max 12) after each send while waiting; already-handled text is ignored so it cannot type twice. NOT reproduced; if it recurs say "ussd log" in chat and send the output.
- `ARCHITECTURE.md` added for review (request path, packages, safety rules, weak points, proposal for one `LocalIntentRouter`).
UNTESTED on a phone. Core tests pass locally.

## v0.8.5 – real step-by-step USSD navigation (fixes "asked for ikali, it didn't enter" and "not learning")
Screenshots: "Show me ikali" produced `data packages > Ikali > Ikali > Ikali` with the ROOT menu each time; USSD Intelligence history only LIVE_UNCHANGED, "Nothing learned".
Cause: every level was requested as a one-shot shortcut code (`*117*1#`); Airtel ignores it and returns the root menu, so nothing deeper was ever reached, browse stored the root under deeper paths, and Discover could not learn past level 1. Live reading only refreshes menus already stored; it never creates them.
- `UssdSessionManager.open(sub, entry, path, cb)`: with reader + call permission it dials the entry code once and `UssdAccessibilityService.typer` types one menu number per screen (`UssdSessionManager.deliverFromReader(text, typer)` returns NOT_MINE/KEEP_OPEN/CLOSE). `core/UssdStepGuard` (3 tests) refuses to type for transaction/loan/PIN/product/missing options and for non-menu screens; stops and closes the pop-up. 25 s timeout per step. Browse, follow-ups, Discover and live navigation all use `open`.
- Same-menu-again detection (browse + follow-ups) so a ignored shortcut is reported and never stored.
- Reader description string now says it may type plain menu numbers; it still never types amounts/numbers/PINs and never reads input fields.
- To learn Ikali: USSD Intelligence > Service > "Ikali Data and Voice *117#" > Discover. (The screen shows stored menus only for the SELECTED service; the screenshot had Airtel Money selected.) Reader must be ON.
UNTESTED on a phone. Unknown: whether HiOS lets ACTION_SET_TEXT/click work on the USSD dialog from this service (Airtel Money automation already does it from the other service, so likely yes). Core tests pass locally.


## v0.9.0 – smart matching on the learned USSD menus
Request: "buy ikali for K2" should read the saved menus, compare names/prices, pick the right option and stop at the stage where the user must decide.
- New pure `ussd/core/UssdIntentMatcher` (7 tests in `UssdIntentMatcherTest`): extracts price (K2 / 2 kwacha / ZMW 2), size (500MB), period (daily/weekly/monthly) and keywords
  (synonym groups: ikali, soche, minutes/voice/calls, data/internet) and scores EVERY stored option label (plus the labels of the route to it). K2 never matches K20.
  Send/pay/loan/PIN style options are never offered. `isConfident` needs a price/size/period hit and a clear margin; otherwise the old live browse runs.
- `UssdBrowseManager.smartMatch` (runs before `parseTopic`): picks the best stored option, opens its parent menu LIVE by typing menu numbers (same `session.open` as before), re-checks the
  option is still there (`verifyLive`) and, if so, reports the match. Purchase/price options are NOT selected: the app says what matched and offers "open the dialer" with the prepared code
  (user presses call, confirms, enters the PIN). Folder options are opened and read. If the live menu changed, the old notes are not used and the live menu is shown.
- Voice "learn the ikali menus" / "discover the bundle menus" (`learnCommand`): runs `UssdLearningEngine` on the bundle service (*117#) without opening the screen. The final summary can be lost if you
  send another message before it finishes (engine drops replies of older requests).
- Crawler is now depth 4 / 60 requests and treats product/price-looking options as leaves: saved by label (they are already in the parent menu), never opened (some networks buy on selection).
- NOT fixed (cannot reproduce here): Discover on "Airtel Money *115#" ends with "Airtel Message Invalid Option Selected" for app-initiated requests. Use the Ikali *117# service for learning.
UNTESTED on a phone. Pure tests only. Next: let the user choose among several matches ("1/2/3"), save learned labels of products from the live menu when read by the reader, show learned tree in the UI.

## v0.9.1 – grounding + learn-all  [commit 617576f, run 48534017541 green]
- Chat AI can no longer pretend: `AssistantSettings.CAPABILITY_RULES` is appended to every system prompt (no USSD/dial/send/balance/menus; never invent codes/prices).
- `AssistantGuards.bareControlReply`: bare "cancel/stop/never mind" and lone option numbers that no flow took are answered locally, never sent to Gemini (2 tests).
- USSD Intelligence "Discover" now reads EVERY service of the selected network in turn (so a failing *115# no longer blocks learning *117# Ikali etc.). 56 pure tests pass.
- Still true: Discover on Airtel Money *115# ends "Invalid Option Selected" for app-initiated requests (cause unknown). Nothing about local LLM done yet (Milestone 3 still open).

## v0.9.2 – passive learning  [commit d6fd745, run 48722407796 green, 64 pure tests pass]
- Every USSD screen seen while the user dials BY HAND (reader service) or while the momo flow drives the dialog (hook in `UssdAutomationService`) is stored under its menu path.
  `core/UssdSessionTracker` places screens: exact match to a stored node (>=0.8 similarity) -> KNOWN; else child of the previous menu via the typed 1-2 digit choice
  (`TYPE_VIEW_TEXT_CHANGED`, accepted only if it is a real option of the menu on screen) or by title echo; else NEW_ROOT -> auto service "Seen on phone: <title>" with placeholder code `?n`.
- Privacy: menus stored in full; input prompts as text; PIN/confirmation/result screens only as their type (`UssdSessionTracker.sanitize`); no raw text for those; transient "running/please wait" screens ignored; digits after a non-menu screen are never treated as choices.
- UI: tap a "Seen on phone" service to set its real dial code (`setServiceCode`). Discover skips services without a valid code.
- Discover now also OPENS Send/Withdraw/Airtime/Payments menus to read options (stops at first input/PIN/confirmation; types only menu numbers; never opens Confirm/Reverse/Loan/Subscribe/PIN-change). Depth 4, 60 requests.
- UNTESTED on a phone. Check: dial *115# by hand and walk to Withdraw; open USSD Intelligence > Stored menus and the "Seen on phone" service; reader must be ON.


## v0.10.0 – network-vs-SIM fix, ZambiaNetworkDetector, bank recognition  [commits c8eb3f8, b2af22d, 1c0642d; CI run 49389203139 green]
**Bug fixed (P0):** "Send 200 to 0966733314 on Airtel" asked "which SIM?". Cause: "on Airtel" was stored only as the *recipient* network, so
`resolveNetworks()` saw two SIMs and asked. Now recipient network and source SIM are separate: `TransactionIntent.recipientNetworkLoose` makes a loosely named
network ("on X", bare X) a SOFT SIM hint; explicit wording ("using/from/via/with/through/my X", "X SIM/line") sets `senderNetwork`. `SimSelector` picks the SIM
(soft hint, or the only SIM whose provider is implemented) and the manager announces "I'll use your Airtel SIM." It still asks when genuinely ambiguous.
**Corrections:** `TransactionUpdates` + `MobileMoneyManager.applyUpdates()` ("actually make it 300", "use my Zamtel SIM", "they're on MTN") update the open
transaction (collecting stages only; never once USSD runs). Choice stages ignore bare "no, 2".
**P1:** `NumberPrefixTable` (configurable, per-row source, `applyOverrides` text format `prefix,NETWORK,CONFIDENCE,source`) + `ZambiaNetworkDetector`
(normalize, detect, resolve: explicit user > verified number > prefix > unknown; `Result.toJson()`). `PhoneNumbers.prefixHint` delegates to it.
Prefix facts: ZICTA/ITU 95/75 Zamtel, 96/76 MTN, 97/77 Airtel, 98 Beeline (HIGH). 55/56/57 are only REPORTED (MEDIUM). NOTE 096 is MTN's range, so the
user's example 0966733314 "on Airtel" is a portability case; the explicit network wins (tested).
**P2 (partial):** `BankDirectory` (aliases, learnAlias), `BankTransferParser`, `BankTransferIntent`, `BankMenuMatcher` (option number always read from the live
screen; missing/ambiguous => null => stop), `TransactionRouter` (reference routes; `liveDriverBuilt` false for bank/e-wallet). Airtel provider now passes the
"Mobile Account" screen on Other Networks. Manager has bank stages (AWAIT_BANK_NAME/ACCOUNT/AMOUNT) with slot filling and "use Absa instead of Zanaco".
**Honest limit:** when bank, account and amount are collected the assistant says it cannot run bank transfers through Airtel USSD yet and sends NOTHING.
**NOT done:** live bank/e-wallet USSD driver; P3 extension of the existing ussd/ learning DB (UssdDatabase, UssdLearningEngine, UssdChangeDetector already exist
from v0.8-0.9: review before adding tables); P4 fictional simulation mode; "read summary aloud/interrupt" UX items; tests #16-#18 only partly covered.
**Decisions to confirm:** "using MTN" (no SIM word) = source service. "pin" as slang for kwacha stays BLOCKED by the PIN guard (`looksLikePin`); not weakened.
The PIN-guard amount exemption now also covers AWAIT_BANK_AMOUNT (same as AWAIT_AMOUNT). Bank list item 12 ("Atlas Mara / Bank of Zambia?") deliberately omitted.
**Never run on the phone.** Repo contains `app/helper-ai-stable.keystore` (signing key committed): consider moving it to a GitHub secret.


## v0.10.1 – live Airtel bank transfer + "Redirecting..." fix  [commit 1877092 + version bump]
**Bug 1 (from a phone screenshot):** Airtel to MTN aborted with "the other-networks menu didn't list MTN. Screen said: Airtel Message Redirecting...".
`AirtelMoneyProvider.decide()` (send money) was the only flow that did not wait on transient screens; balance and cash-out already did. Now any
no-menu/no-input INFO screen is waited out in every phase except VERIFY. Regression tests in `BankFlowTest`.
**Bank transfer driver (was refused with "I can't run bank transfers yet"):** `AirtelMoneyProvider.decideBank` walks Send Money -> Banks -> Transfer to Bank ->
bank (matched by LABEL on the live list; "n" = next page, max 4 pages; stops if the bank is not listed) -> account -> amount -> summary.
`BankSummaryVerifier` then requires bank, account number and amount to match and the account HOLDER NAME to be present; the fee is read when shown (missing fee is
reported, not invented). Only then does the manager enter AWAITING_USER_PIN and HALT; the user types the PIN. Before dialling, the assistant asks "Shall I continue?"
(`AWAIT_BANK_CONFIRM`; "make it 100" / "use Absa instead" still update the slots there). Result screens are read aloud as "Airtel Money says: ..."; success is never
claimed by the assistant itself.
**Unverified on a real phone:** the bank flow is built from the reference observations in the spec (labels "Banks", "Transfer to Bank", summary layout). If a label differs the
run stops with "Unexpected Airtel screen ..." and sends nothing: please send the screen text/screenshot and adjust `decideBank`.
**Still not done:** e-wallet driver (reference path in `TransactionRouter`, `liveDriverBuilt` false); P3 learning-DB extension; P4 simulation mode.
