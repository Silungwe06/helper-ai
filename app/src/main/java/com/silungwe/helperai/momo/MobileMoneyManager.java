package com.silungwe.helperai.momo;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import com.silungwe.helperai.assistant.AssistantResponse;
import com.silungwe.helperai.voice.RecognitionAlternatives;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.silungwe.helperai.momo.TransactionStateManager.State;

/**
 * Orchestrates a voice-prepared mobile money transaction: understands the request, resolves the
 * recipient and networks, drives the provider's USSD menus through {@link UssdAutomationService},
 * verifies the provider's recipient name and amount, and then STOPS so the user can type their own
 * PIN. The PIN is never requested, read, stored or sent anywhere.
 *
 * Main thread only.
 */
public final class MobileMoneyManager {

    /** Receives messages that arise outside a user turn (USSD results, permission results...). */
    public interface Listener {
        void onMoneyResponse(AssistantResponse response);
    }

    private enum Stage {
        NONE, AWAIT_RECIPIENT, AWAIT_CONTACT_PERMISSION, AWAIT_CONTACT_CHOICE, AWAIT_NUMBER_CHOICE,
        AWAIT_PHONE_PERMISSION, AWAIT_SENDER_SIM, AWAIT_RECIPIENT_NETWORK, AWAIT_AMOUNT,
        AWAIT_ACCESSIBILITY, USSD_RUNNING, AWAIT_FINAL, AWAIT_BALANCE, AWAIT_AGENT,
        AWAIT_BANK_NAME, AWAIT_BANK_ACCOUNT, AWAIT_BANK_AMOUNT, AWAIT_BANK_CONFIRM
    }

    private static final long FIRST_SCREEN_TIMEOUT_MS = 45000;
    private static final long STEP_TIMEOUT_MS = 30000;
    private static final long PIN_STAGE_TIMEOUT_MS = 180000;

    private static MobileMoneyManager instance;

    public static synchronized MobileMoneyManager get(Context context) {
        if (instance == null) instance = new MobileMoneyManager(context.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final TransactionStateManager state = new TransactionStateManager();
    private final TransactionConfirmationManager confirm = new TransactionConfirmationManager();
    private final ContactResolver contacts;
    private final NetworkDetectionManager net;
    private final UssdSessionManager session = new UssdSessionManager();
    private final Map<MobileNetwork, MobileMoneyProvider> providers =
            new EnumMap<MobileNetwork, MobileMoneyProvider>(MobileNetwork.class);
    private Listener listener;
    private Stage stage = Stage.NONE;

    // Current transaction
    private String spokenName;
    private String contactName;
    private String number;
    private BigDecimal amount;
    private MobileNetwork recipientNetwork = MobileNetwork.UNKNOWN;
    /** Network named loosely ("... on Airtel"): a soft hint for which SIM to pay from, never a requirement. */
    private MobileNetwork senderSoft = MobileNetwork.UNKNOWN;
    /** Bank-transfer request being collected over several turns (bank, account, amount). */
    private BankTransferIntent bankIntent;
    private final BankDirectory banks = BankDirectory.defaults();
    private MobileNetwork recipientHint = MobileNetwork.UNKNOWN;
    private boolean hintAsked;
    private MobileNetwork senderPref = MobileNetwork.UNKNOWN;
    private NetworkDetectionManager.SimInfo sim;
    private MobileMoneyProvider provider;
    private FlowContext flow;
    private List<ContactResolver.Candidate> choices = new ArrayList<ContactResolver.Candidate>();
    private String carry = "";
    private int verifyWaits;
    /** True while a balance check (not a payment) is running. */
    private boolean balanceMode;
    /** True while an agent cash-out is running. */
    private boolean withdrawMode;
    /** A live bank transfer (as opposed to still collecting its details). */
    private boolean bankMode;
    private String agentCode;
    /** Contacts found for the name being resolved (kept so a chosen person's other numbers can be offered). */
    private List<ContactResolver.Candidate> lastFound = new ArrayList<ContactResolver.Candidate>();

    private final Runnable ussdTimeout = new Runnable() {
        @Override
        public void run() {
            if (stage != Stage.USSD_RUNNING) return;
            String extra = flow != null && flow.amountTyped
                    ? " I did not retry. Check your SMS or balance before trying again." : " I did not retry.";
            end(State.FAILED, "The " + provider.network().serviceName
                    + " session did not respond in time, so I stopped." + extra, true, true);
        }
    };

    private final Runnable finalTimeout = new Runnable() {
        @Override
        public void run() {
            if (stage == Stage.AWAIT_BALANCE) {
                end(State.CANCELLED, "I didn't see your balance on the screen. It may arrive by SMS.", false, false);
                return;
            }
            if (stage != Stage.AWAIT_FINAL) return;
            end(State.CANCELLED, "I can't see the result of the " + (withdrawMode ? "cash out" : "payment")
                    + ". Check your SMS or balance before trying again, so it isn't done twice.", false, false);
        }
    };

    private MobileMoneyManager(Context app) {
        this.app = app;
        this.contacts = new ContactResolver(app);
        this.net = new NetworkDetectionManager(app);
        providers.put(MobileNetwork.AIRTEL, new AirtelMoneyProvider());
        providers.put(MobileNetwork.MTN, new MtnMomoProvider());
        providers.put(MobileNetwork.ZAMTEL, new ZamtelKwachaProvider());
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    // ------------------------------------------------------------------ service-facing API

    public boolean isUssdSessionActive() {
        return (stage == Stage.USSD_RUNNING || stage == Stage.AWAIT_BALANCE || stage == Stage.AWAIT_FINAL)
                && session.isActive();
    }
    public boolean isUssdHalted() { return session.isHalted(); }
    public void noteIgnoredPackage(String pkg) { session.noteIgnoredPackage(pkg); }

    /** Called by the accessibility service when it could not carry out an action. */
    public void failFromService(String why) {
        if (stage == Stage.USSD_RUNNING) end(State.FAILED, why + " I did not retry.", true, false);
    }

    // ------------------------------------------------------------------ user turn

    /** Handles a user message, or returns null when it has nothing to do with money. */
    public AssistantResponse tryHandle(String input) {
        if (input == null) return null;
        String raw = SpeechFixer.fix(input.trim());
        if (raw.isEmpty()) return null;
        String lower = raw.toLowerCase(Locale.ROOT);
        nameAlts = nameGuesses(raw);

        if (isPinAttempt(raw, lower)) {
            return AssistantResponse.reply("Please don't tell me your PIN. Enter it yourself on the "
                    + "provider's screen. I never ask for it, read it, store it or send it anywhere.");
        }
        if (lower.contains("ussd") && lower.contains("log")) {
            return AssistantResponse.reply(session.dump());
        }

        if (stage == Stage.NONE && TransactionIntentParser.isBalanceRequest(raw)) return startBalance(raw);
        if (stage == Stage.NONE && TransactionIntentParser.isWithdrawRequest(raw)) return startWithdraw(raw);

        if (stage != Stage.NONE) {
            if (TransactionIntentParser.isCancel(raw)) return cancelByUser();
            // A general question or command ("How smart are you?") is not an answer: drop the money
            // request and let the normal assistant reply, instead of trapping the user in the dialogue.
            if (canAbandonForChat() && ConversationGuards.isChatQuestion(raw)) {
                end(State.CANCELLED, null, false, false);
                Toast.makeText(app, "Money request cancelled.", Toast.LENGTH_SHORT).show();
                return null;
            }
            AssistantResponse upd = applyUpdates(raw);
            if (upd != null) { misses = 0; return upd; }
            AssistantResponse r = handleAnswer(raw);
            if (r != null) { misses = 0; return r; }
            if (isCollecting()) {
                BankTransferIntent freshBank = BankTransferParser.parse(raw, banks);
                if (freshBank != null) { misses = 0; return startBank(freshBank); }
                TransactionIntent fresh = TransactionIntentParser.parse(raw);
                if (fresh != null) { misses = 0; return startTransaction(fresh); }
                // Backstop: never repeat the same question forever.
                if (++misses >= 3) {
                    end(State.CANCELLED, null, false, false);
                    return AssistantResponse.reply("I'm not getting that, so I've dropped the money request. "
                            + "Say send money again whenever you're ready.");
                }
            }
            return say(reprompt());
        }

        BankTransferIntent bankRequest = BankTransferParser.parse(raw, banks);
        if (bankRequest != null) return startBank(bankRequest);
        TransactionIntent intent = TransactionIntentParser.parse(raw);
        if (intent == null) return staleFollowUp(lower);
        return startTransaction(intent);
    }

    /** What to store in the visible/AI-bound conversation history for a user message. */
    public String sanitizeForHistory(String text) {
        if (text == null) return "";
        String raw = text.trim();
        return isPinAttempt(raw, raw.toLowerCase(Locale.ROOT)) ? "[hidden: looked like a PIN]" : text;
    }

    private boolean isPinAttempt(String raw, String lower) {
        if (!TransactionIntentParser.looksLikePin(raw)) return false;
        boolean mentionsPin = lower.contains("pin");
        if ((stage == Stage.AWAIT_AMOUNT || stage == Stage.AWAIT_BANK_AMOUNT) && !mentionsPin) return false; // "1000" is an amount here
        if (stage == Stage.AWAIT_AGENT && !mentionsPin) return false;  // "5736" is an agent code here
        return stage != Stage.NONE || mentionsPin;
    }

    private int misses;
    private long lastEndedMs;

    private static final java.util.regex.Pattern BARE_FOLLOW_UP = java.util.regex.Pattern.compile(
            "^(please )?(yes|yeah|yep|yup|ok|okay|sure|no|nope|cancel|retry|try again|again|go ahead|proceed|do it|continue|"
                    + "start over|redo|confirm)( (please|and|it|that|now|again|try again|start over))*$");

    /**
     * A bare "yes" / "try again" right after a request ended must never reach the cloud AI: it would pretend
     * to restart the transaction. Nothing has been restarted, so say so.
     */
    private AssistantResponse staleFollowUp(String lower) {
        if (stage != Stage.NONE || lastEndedMs == 0) return null;
        if (System.currentTimeMillis() - lastEndedMs > 30L * 60L * 1000L) return null;
        String q = lower.replaceAll("[^a-z ]", " ").replaceAll("\\s+", " ").trim();
        if (!BARE_FOLLOW_UP.matcher(q).matches()) return null;
        return AssistantResponse.reply("No transaction is in progress and I haven't sent anything. If the last one stopped or "
                + "timed out, check your SMS or balance first, because it may have gone through. I never retry on my own. "
                + "To start again, say the full request, for example: cash out 20 kwacha from agent 0976144614.");
    }
    /** Other names the recognizer may have heard for the current message (best first). */
    private List<String> nameAlts = new ArrayList<String>();

    /** Stages that wait for a name, contact or number, where a stray question should end the request. */
    private boolean canAbandonForChat() {
        return stage == Stage.AWAIT_RECIPIENT || stage == Stage.AWAIT_CONTACT_CHOICE
                || stage == Stage.AWAIT_NUMBER_CHOICE || stage == Stage.AWAIT_CONTACT_PERMISSION;
    }

    private boolean isCollecting() {
        return stage != Stage.NONE && stage != Stage.USSD_RUNNING && stage != Stage.AWAIT_FINAL
                && stage != Stage.AWAIT_BALANCE;
    }

    private AssistantResponse startTransaction(TransactionIntent ti) {
        if (stage == Stage.USSD_RUNNING || stage == Stage.AWAIT_FINAL || stage == Stage.AWAIT_BALANCE) {
            return say("A transaction is already in progress. Say cancel first if you want to stop it.");
        }
        resetTxn();
        spokenName = ti.recipientName;
        number = ti.recipientNumber;
        contactName = (number != null) ? ti.recipientName : null;
        amount = ti.amount;
        recipientNetwork = ti.recipientNetwork;
        senderPref = ti.senderNetwork;
        senderSoft = ti.recipientNetworkLoose ? ti.recipientNetwork : MobileNetwork.UNKNOWN;
        state.reset();
        state.transition(State.IDENTIFYING_RECIPIENT);
        return advance();
    }

    // ------------------------------------------------------------------ bank transfers (slot filling)

    private boolean isBankStage() {
        return stage == Stage.AWAIT_BANK_NAME || stage == Stage.AWAIT_BANK_ACCOUNT || stage == Stage.AWAIT_BANK_AMOUNT
                || stage == Stage.AWAIT_BANK_CONFIRM;
    }

    private AssistantResponse startBank(BankTransferIntent b) {
        if (stage == Stage.USSD_RUNNING || stage == Stage.AWAIT_FINAL || stage == Stage.AWAIT_BALANCE) {
            return say("A transaction is already in progress. Say cancel first if you want to stop it.");
        }
        resetTxn();
        bankIntent = b;
        return advanceBank();
    }

    /** Asks only for what is still missing; bank, account and amount are kept between turns. */
    private AssistantResponse advanceBank() {
        BankTransferIntent b = bankIntent;
        if (b == null) return null;
        if (b.bank == null) {
            stage = Stage.AWAIT_BANK_NAME;
            return say("Which bank should I send it to?");
        }
        if (b.accountNumber == null) {
            stage = Stage.AWAIT_BANK_ACCOUNT;
            return say("Sure. What's the " + b.bank.displayName + " account number?");
        }
        if (b.amount == null) {
            stage = Stage.AWAIT_BANK_AMOUNT;
            return say("How much should I send to " + b.bank.displayName + "?");
        }
        // Everything is collected. Be honest about what this version can do with it.
        TransactionRouter.Route route = TransactionRouter.route(MobileNetwork.AIRTEL,
                TransactionRouter.Destination.BANK, MobileNetwork.UNKNOWN);
        String summary = "I've got " + b.bank.displayName + ", account " + b.accountNumber + ", and K"
                + b.amount.stripTrailingZeros().toPlainString() + ". ";
        if (route.liveDriverBuilt) {
            stage = Stage.AWAIT_BANK_CONFIRM;
            return say(summary + "I'll send it from your Airtel Money. Shall I continue?");
        }
        String text = route.liveDriverBuilt
                ? summary + "Let's proceed."
                : summary + "I can't run bank transfers through the Airtel menu yet, so I have not sent anything. "
                + "To do it yourself, open Airtel Money, choose Send Money, then Banks, then Transfer to Bank. "
                + "Check the bank, account number, name and fee on the screen before you enter your PIN.";
        resetTxn();
        lastEndedMs = System.currentTimeMillis();
        return say(text);
    }

    // ------------------------------------------------------------------ bank transfer: live run

    /** The user said yes. Dial Airtel Money and walk to the summary screen; the PIN stays theirs. */
    private AssistantResponse startBankRun() {
        BankTransferIntent b = bankIntent;
        if (b == null || !b.missingFields().isEmpty()) return null;
        bankMode = true;
        senderPref = MobileNetwork.AIRTEL;      // bank transfers are only built for Airtel Money
        senderSoft = MobileNetwork.UNKNOWN;
        recipientNetwork = MobileNetwork.UNKNOWN;
        sim = null;
        provider = null;
        flow = null;
        state.reset();
        if (!state.transition(State.IDENTIFYING_RECIPIENT)) return internalError();
        return advanceBankRun();
    }

    private AssistantResponse advanceBankRun() {
        if (bankIntent == null) return null;
        if (!advanceTo(State.RESOLVING_NETWORK)) return internalError();
        AssistantResponse n = resolveNetworks();
        if (n != null) return n;
        if (provider == null || !provider.supportsBank()) {
            String msg = "Bank transfers aren't built for that SIM yet. Nothing was sent.";
            end(State.FAILED, msg, true, false);
            return AssistantResponse.error(msg);
        }
        if (!advanceTo(State.REQUESTING_AMOUNT)) return internalError();
        return startBankUssd();
    }

    private AssistantResponse startBankUssd() {
        if (!UssdAutomationService.isEnabled(app)) return accessibilityPrompt();
        Intent call = buildCallIntent();
        if (call == null) {
            String msg = "I couldn't tell which SIM to dial on. Set the " + provider.network().shortName
                    + " SIM as your default for calls and try again.";
            end(State.FAILED, msg, true, false);
            return AssistantResponse.error(msg);
        }
        if (!advanceTo(State.STARTING_USSD)) return internalError();
        BankTransferIntent b = bankIntent;
        flow = new FlowContext(b.accountNumber, b.amount, MobileNetwork.UNKNOWN);
        flow.bank = b.bank;
        flow.bankDirectory = banks;
        verifyWaits = 0;
        session.begin();
        session.startTimer(FIRST_SCREEN_TIMEOUT_MS, ussdTimeout);
        stage = Stage.USSD_RUNNING;
        String tail = b.accountNumber.length() > 4 ? b.accountNumber.substring(b.accountNumber.length() - 4) : b.accountNumber;
        String text = carry + "Preparing your " + provider.network().serviceName + " transfer of "
                + TransactionConfirmationManager.spokenKwacha(b.amount) + " to " + b.bank.displayName
                + " account ending " + tail + ".";
        carry = "";
        return AssistantResponse.launch(text, call);
    }

    /** Airtel's summary is on screen: bank, account, amount and holder must match before the PIN stage. */
    private UssdAction verifyBankNow(UssdScreen s) {
        BankTransferIntent b = bankIntent;
        if (b == null) return failAction("I lost track of the bank transfer details, so I stopped.");
        if (s.kind == UssdScreen.Kind.INFO && !s.hasInput
                && UssdScreenParser.extractAmounts(s.text).isEmpty() && verifyWaits < 2) {
            verifyWaits++;
            return UssdAction.waitForScreen();
        }
        if (!moveTo(State.VERIFYING_RECIPIENT)) {
            return failAction("Internal state error: " + state.lastError());
        }
        BankSummaryVerifier.Outcome o = BankSummaryVerifier.verify(banks, b.bank, b.accountNumber, b.amount, s.text);
        if (!o.ok()) {
            String why = BankSummaryVerifier.explain(o, b.bank, b.accountNumber, b.amount);
            end(State.CANCELLED, "I cancelled the bank transfer. " + why + " Nothing was sent.", true, false);
            return UssdAction.fail(why);
        }
        state.markRecipientVerified();
        state.markAmountVerified();
        if (!state.transition(State.AWAITING_USER_PIN)) {
            return failAction("Safety check refused the PIN stage: " + state.lastError());
        }
        session.cancelTimer();
        session.startTimer(PIN_STAGE_TIMEOUT_MS, finalTimeout);
        stage = Stage.AWAIT_FINAL;
        String card = BankSummaryVerifier.card(o, b.bank.displayName, b.amount);
        String spoken = BankSummaryVerifier.spoken(o, b.bank.displayName, b.amount);
        Toast.makeText(app, card, Toast.LENGTH_LONG).show();
        post(AssistantResponse.reply(card).withSpoken(spoken));
        return UssdAction.halt();
    }

    /** "Change the amount to K150", "Actually use Absa instead of Zanaco": update, don't restart. */
    private AssistantResponse applyBankUpdates(String raw) {
        if (bankIntent == null) return null;
        StringBuilder said = new StringBuilder();
        BankDirectory.Bank nb = BankTransferParser.parseBankChange(raw, banks);
        if (nb != null && nb != bankIntent.bank) {
            bankIntent.bank = nb;
            said.append("Okay, using ").append(nb.displayName).append(". ");
        }
        TransactionUpdates.Update u = TransactionUpdates.parse(raw);
        if (u.newAmount != null) {
            bankIntent.amount = u.newAmount;
            said.append("Okay, the amount is now K").append(u.newAmount.stripTrailingZeros().toPlainString()).append(". ");
        }
        if (said.length() == 0) return null;
        carry = said.toString();
        return advanceBank();
    }

    /** Stages where the transaction is still being collected and a correction can safely change it. */
    private boolean canUpdateContext() {
        return stage == Stage.AWAIT_RECIPIENT || stage == Stage.AWAIT_CONTACT_CHOICE
                || stage == Stage.AWAIT_NUMBER_CHOICE || stage == Stage.AWAIT_SENDER_SIM
                || stage == Stage.AWAIT_RECIPIENT_NETWORK || stage == Stage.AWAIT_AMOUNT;
    }

    /**
     * Mid-conversation corrections ("actually make it 300", "use my Airtel SIM", "they're on MTN")
     * update the transaction in progress instead of starting a new one or repeating a question.
     * Nothing here runs once USSD has started.
     */
    private AssistantResponse applyUpdates(String raw) {
        if (isBankStage()) return applyBankUpdates(raw);
        if (!canUpdateContext()) return null;
        TransactionUpdates.Update u = TransactionUpdates.parse(raw);
        if (!u.any()) return null;
        // While a network question is pending, plain network answers belong to handleAnswer().
        boolean netQuestion = stage == Stage.AWAIT_SENDER_SIM || stage == Stage.AWAIT_RECIPIENT_NETWORK;
        StringBuilder said = new StringBuilder();
        // While the user is choosing between contacts or numbers, a bare "no, 2" is a choice, not an amount.
        boolean choiceStage = stage == Stage.AWAIT_CONTACT_CHOICE || stage == Stage.AWAIT_NUMBER_CHOICE;
        if (choiceStage && u.newAmount != null
                && !raw.toLowerCase(Locale.ROOT).matches(".*(make it|change|set |update|kwacha|zmw|\\bk ?\\d).*")) {
            u.newAmount = null;
        }
        if (u.newAmount != null) {
            amount = u.newAmount;
            said.append("Okay, the amount is now K").append(amount.stripTrailingZeros().toPlainString()).append(". ");
        }
        if (!netQuestion && u.newRecipientNetwork.isKnown()) {
            recipientNetwork = u.newRecipientNetwork;
            said.append("Noted, the recipient is on ").append(recipientNetwork.shortName).append(". ");
        }
        if (!netQuestion && u.newSender.isKnown()) {
            senderPref = u.newSender;
            sim = null;
            provider = null; // pick the SIM again with the new choice
            said.append("Okay, switching to your ").append(senderPref.shortName).append(" SIM. ");
        }
        if (said.length() == 0) return null;
        carry = said.toString();
        return advance();
    }

    private void resetTxn() {
        misses = 0;
        spokenName = null; contactName = null; number = null; amount = null;
        recipientNetwork = MobileNetwork.UNKNOWN; recipientHint = MobileNetwork.UNKNOWN; hintAsked = false;
        senderPref = MobileNetwork.UNKNOWN; senderSoft = MobileNetwork.UNKNOWN; sim = null; provider = null; flow = null;
        choices = new ArrayList<ContactResolver.Candidate>(); carry = ""; verifyWaits = 0;
        stage = Stage.NONE;
        bankIntent = null;
        bankMode = false;
        balanceMode = false;
        withdrawMode = false;
        agentCode = null;
        lastFound = new ArrayList<ContactResolver.Candidate>();
    }

    // ------------------------------------------------------------------ dialogue

    private AssistantResponse handleAnswer(String raw) {
        switch (stage) {
            case AWAIT_RECIPIENT: {
                String n = TransactionIntentParser.parsePhoneNumber(raw);
                if (n != null) { number = n; spokenName = null; contactName = null; return advance(); }
                String name = TransactionIntentParser.parseNameAnswer(raw);
                if (name == null) return null;
                spokenName = name;
                return advance();
            }
            case AWAIT_AMOUNT: {
                BigDecimal a = TransactionIntentParser.parseAmountAnswer(raw);
                if (a == null) return null;
                amount = a;
                return advance();
            }
            case AWAIT_AGENT: {
                String code = TransactionIntentParser.parseAgentCode(raw);
                if (code == null) return null;
                agentCode = code;
                return advance();
            }
            case AWAIT_CONTACT_CHOICE: {
                int i = pickCandidate(raw);
                if (i < 0 && choices.size() == 1 && TransactionIntentParser.isYes(raw)) i = 0;
                if (i < 0 && (ConversationGuards.isNoneOfThem(raw)
                        || (choices.size() == 1 && TransactionIntentParser.isNo(raw)))) {
                    choices.clear();
                    spokenName = null;
                    stage = Stage.AWAIT_RECIPIENT;
                    return say("Okay. Say the name again, or tell me the phone number.");
                }
                if (i < 0) {
                    String letter = ConversationGuards.parseLetterFilter(raw);
                    if (letter != null) return listByLetter(letter);
                    // Not one of the choices: treat the reply as a NEW name and search the contacts again.
                    String again = TransactionIntentParser.parseNameAnswer(raw);
                    if (again == null) return null;
                    choices.clear();
                    number = null;
                    spokenName = again;
                    return advance();
                }
                ContactResolver.Candidate c = choices.get(i);
                contactName = c.name; spokenName = c.name; number = c.number;
                carry = "Okay, " + c.name + ". ";
                // The chosen person may have more than one number: let the user pick.
                List<ContactResolver.Candidate> mine = new ArrayList<ContactResolver.Candidate>();
                for (ContactResolver.Candidate x : lastFound) {
                    if (x.name.equalsIgnoreCase(c.name)) mine.add(x);
                }
                if (mine.size() > 1) {
                    choices = mine;
                    number = null;
                    stage = Stage.AWAIT_NUMBER_CHOICE;
                    return say(describeNumbers(mine));
                }
                choices.clear();
                return advance();
            }
            case AWAIT_NUMBER_CHOICE: {
                int i = TransactionIntentParser.parseChoice(raw, choices.size());
                if (i < 0) {
                    String digits = raw.replaceAll("[^0-9]", "");
                    if (digits.length() >= 3) {
                        for (int k = 0; k < choices.size(); k++) {
                            if (choices.get(k).number.endsWith(digits)) { i = k; break; }
                        }
                    }
                }
                if (i < 0) return null;
                number = choices.get(i).number;
                choices.clear();
                return advance();
            }
            case AWAIT_SENDER_SIM: {
                MobileNetwork n = MobileNetwork.fromText(raw);
                if (!n.isKnown()) return null;
                senderPref = n;
                return advance();
            }
            case AWAIT_RECIPIENT_NETWORK: {
                MobileNetwork named = MobileNetwork.fromText(raw);
                if (named.isKnown()) { recipientNetwork = named; return advance(); }
                if (recipientHint.isKnown() && TransactionIntentParser.isYes(raw)) {
                    recipientNetwork = recipientHint;
                    return advance();
                }
                if (recipientHint.isKnown() && TransactionIntentParser.isNo(raw)) {
                    recipientHint = MobileNetwork.UNKNOWN;
                    return advance();
                }
                return null;
            }
            case AWAIT_CONTACT_PERMISSION: {
                String n = TransactionIntentParser.parsePhoneNumber(raw);
                if (n == null) return null;
                number = n; spokenName = null; contactName = null;
                return advance();
            }
            case AWAIT_BANK_CONFIRM: {
                if (bankIntent == null) return null;
                if (TransactionIntentParser.isYes(raw)) return startBankRun();
                if (TransactionIntentParser.isNo(raw)) {
                    end(State.CANCELLED, null, false, false);
                    return AssistantResponse.reply("Okay, I've cancelled it. Nothing was sent.");
                }
                return null;
            }
            case AWAIT_BANK_NAME: {
                BankDirectory.Bank bk = banks.resolve(raw);
                if (bk == null || bankIntent == null) return null;
                bankIntent.bank = bk;
                return advanceBank();
            }
            case AWAIT_BANK_ACCOUNT: {
                String acct = BankTransferParser.parseAccountAnswer(raw);
                if (acct == null || bankIntent == null) return null;
                bankIntent.accountNumber = acct;
                return advanceBank();
            }
            case AWAIT_BANK_AMOUNT: {
                BigDecimal amt = TransactionIntentParser.parseAmountAnswer(raw);
                if (amt == null || bankIntent == null) return null;
                bankIntent.amount = amt;
                return advanceBank();
            }
            case AWAIT_ACCESSIBILITY: {
                String l = raw.toLowerCase(Locale.ROOT);
                if (l.contains("continue") || l.contains("done") || l.contains("ready")
                        || TransactionIntentParser.isYes(raw)) {
                    return advance();
                }
                return null;
            }
            case AWAIT_BALANCE:
                return say("Enter your PIN yourself on the " + provider.network().shortName
                        + " screen. I'll read out your balance when it appears, or say cancel.");
            case USSD_RUNNING:
                return say("I'm working on the " + (provider == null ? "provider" : provider.network().serviceName)
                        + " screen. Say cancel to stop.");
            case AWAIT_FINAL: {
                String l = raw.toLowerCase(Locale.ROOT);
                if (l.matches(".*\\b(done|paid|completed|sent|finished|complete)\\b.*")) return completeByUser();
                return say("Enter your PIN yourself on the " + provider.network().shortName
                        + " screen to authorize, or say cancel. Say done once you've finished.");
            }
            default:
                return null;
        }
    }

    private String reprompt() {
        switch (stage) {
            case AWAIT_RECIPIENT: return "Who should I send it to? Say a contact name or a phone number.";
            case AWAIT_AMOUNT: return withdrawMode
                    ? "How much should I withdraw? For example, two hundred kwacha."
                    : "How much should I send? For example, one hundred kwacha.";
            case AWAIT_AGENT: return "What is the agent's code or number? Say the digits.";
            case AWAIT_CONTACT_CHOICE: return "Which contact do you mean? Say first, second, the name, or something like starting with M.";
            case AWAIT_NUMBER_CHOICE: return "Which number? Say first, second, or the last digits.";
            case AWAIT_BANK_NAME: return "Which bank should I send it to? For example Zanaco, Absa or Stanbic.";
            case AWAIT_BANK_ACCOUNT: return "What's the account number? Say or type the digits.";
            case AWAIT_BANK_CONFIRM: return "Shall I continue with the bank transfer? Say yes or no, or say cancel.";
            case AWAIT_BANK_AMOUNT: return "How much should I send? For example, one hundred kwacha.";
            case AWAIT_SENDER_SIM: return "Which service should I use: Airtel, MTN or Zamtel?";
            case AWAIT_RECIPIENT_NETWORK: return recipientHint.isKnown()
                    ? "Is that number on " + recipientHint.shortName + "? Say yes or no."
                    : "Which network is that number on: Airtel, MTN or Zamtel?";
            case AWAIT_CONTACT_PERMISSION: return "I'm waiting for contacts permission. Allow it, or tell me the phone number.";
            case AWAIT_PHONE_PERMISSION: return "I'm waiting for phone permission. Allow it on the screen, or say cancel.";
            case AWAIT_ACCESSIBILITY: return "Turn on the Helper AI USSD service in Accessibility settings, then say continue.";
            default: return "Say cancel to stop the transaction.";
        }
    }

    private int pickCandidate(String raw) {
        int i = TransactionIntentParser.parseChoice(raw, choices.size());
        if (i >= 0) return i;
        String l = raw.toLowerCase(Locale.ROOT);
        int hit = -1;
        int hits = 0;
        for (int k = 0; k < choices.size(); k++) {
            String name = choices.get(k).name.toLowerCase(Locale.ROOT);
            boolean match = l.contains(name);
            if (!match) {
                for (String t : name.split("[^a-z0-9']+")) {
                    if (t.length() >= 3 && l.contains(t) && uniqueToken(t, k)) { match = true; break; }
                }
            }
            if (match) { hit = k; hits++; }
        }
        return hits == 1 ? hit : -1;
    }

    private boolean uniqueToken(String token, int owner) {
        for (int k = 0; k < choices.size(); k++) {
            if (k != owner && choices.get(k).name.toLowerCase(Locale.ROOT).contains(token)) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ the pre-USSD pipeline

    /** Moves forward through IDENTIFY -> NETWORK -> AMOUNT -> USSD, asking for whatever is missing. */
    private AssistantResponse advance() {
        if (balanceMode) return advanceBalance();
        if (withdrawMode) return advanceWithdraw();
        if (bankMode) return advanceBankRun();
        // IDENTIFYING_RECIPIENT
        if (number == null) {
            if (spokenName == null) {
                stage = Stage.AWAIT_RECIPIENT;
                return say("Who should I send it to? Say a contact name or a phone number.");
            }
            if (!contacts.hasPermission()) {
                stage = Stage.AWAIT_CONTACT_PERMISSION;
                return AssistantResponse.needPermissions("I need permission to read your contacts so I can "
                        + "find " + spokenName + ". Or just tell me their phone number.",
                        new String[]{Manifest.permission.READ_CONTACTS});
            }
            List<ContactResolver.Candidate> found = contacts.find(spokenName, nameAlts);
            if (found.isEmpty()) {
                String missing = spokenName;
                spokenName = null;
                stage = Stage.AWAIT_RECIPIENT;
                return say("I couldn't find " + missing + " in your contacts with a valid mobile number. "
                        + "Tell me another name, or say the phone number.");
            }
            lastFound = found;
            List<ContactResolver.Candidate> perName = distinctByName(found);
            // Anything that is not one exact match is shown to the user to choose from: speech recognition
            // often mishears names ("Chand" for "Chanda"), so nothing close is picked silently.
            boolean singleExact = perName.size() == 1 && perName.get(0).exact;
            if (!singleExact) {
                if (perName.size() > 5) perName = new ArrayList<ContactResolver.Candidate>(perName.subList(0, 5));
                choices = perName;
                stage = Stage.AWAIT_CONTACT_CHOICE;
                return askContactChoice(spokenName, perName);
            }
            if (found.size() > 1) {
                choices = found;
                stage = Stage.AWAIT_NUMBER_CHOICE;
                StringBuilder sb = new StringBuilder(found.get(0).name + " has " + found.size() + " numbers: ");
                for (int i = 0; i < found.size(); i++) {
                    if (i > 0) sb.append(i == found.size() - 1 ? " and " : ", ");
                    sb.append("number ").append(i + 1).append(" ending ")
                            .append(PhoneNumbers.lastDigits(found.get(i).number, 3));
                }
                return say(sb.append(". Which one?").toString());
            }
            contactName = found.get(0).name;
            number = found.get(0).number;
            carry = "I found " + contactName + ". ";
        }

        // RESOLVING_NETWORK
        if (!advanceTo(State.RESOLVING_NETWORK)) return internalError();
        AssistantResponse n = resolveNetworks();
        if (n != null) return n;

        // REQUESTING_AMOUNT
        if (!advanceTo(State.REQUESTING_AMOUNT)) return internalError();
        if (amount == null) {
            stage = Stage.AWAIT_AMOUNT;
            return say("How much do you want to send?");
        }
        return startUssd();
    }

    /** Shows the matching contacts as a numbered list and asks which one is meant. */
    /** The recognizer's other guesses for this message, reduced to the name part where possible. */
    private List<String> nameGuesses(String raw) {
        List<String> out = new ArrayList<String>();
        for (String alt : RecognitionAlternatives.othersFor(raw)) {
            String name;
            if (stage == Stage.NONE) {
                TransactionIntent t = TransactionIntentParser.parse(alt);
                name = t == null ? null : t.recipientName;
            } else {
                name = TransactionIntentParser.parseNameAnswer(alt);
            }
            if (name != null && !out.contains(name)) out.add(name);
        }
        return out;
    }

    /** "Show me the ones with M": lists the contacts that have a word starting with the letter. */
    private AssistantResponse listByLetter(String letter) {
        String L = letter.toUpperCase(Locale.ROOT);
        List<ContactResolver.Candidate> all = contacts.findByLetter(letter);
        if (all.isEmpty()) {
            return say("I couldn't find any contacts starting with " + L + ". Say another letter or a name.");
        }
        lastFound = all;
        List<ContactResolver.Candidate> per = distinctByName(all);
        int total = per.size();
        if (total > 5) per = new ArrayList<ContactResolver.Candidate>(per.subList(0, 5));
        choices = per;
        stage = Stage.AWAIT_CONTACT_CHOICE;
        StringBuilder sb = new StringBuilder(total > 5
                ? "You have " + total + " contacts with " + L + ". The first five are: "
                : "Contacts with " + L + ": ");
        for (int i = 0; i < per.size(); i++) {
            if (i > 0) sb.append(i == per.size() - 1 ? " and " : ", ");
            sb.append(per.get(i).name);
        }
        sb.append(total > 5 ? ". Say the name, or give me more letters." : ". Which one?");
        return say(sb.toString());
    }

    private AssistantResponse askContactChoice(String heard, List<ContactResolver.Candidate> list) {
        StringBuilder shown = new StringBuilder();
        StringBuilder spoken = new StringBuilder();
        if (list.size() == 1) {
            ContactResolver.Candidate c = list.get(0);
            shown.append("I couldn't find exactly \"").append(heard).append("\". Did you mean:\n1. ")
                    .append(c.name).append(" (").append(PhoneNumbers.pretty(c.number)).append(")\nSay yes or no.");
            spoken.append("I couldn't find exactly ").append(heard).append(". Did you mean ")
                    .append(c.name).append("? Say yes or no.");
        } else {
            shown.append("Contacts that match \"").append(heard).append("\":\n");
            spoken.append("I found ").append(list.size()).append(" contacts that match ").append(heard).append(": ");
            for (int i = 0; i < list.size(); i++) {
                ContactResolver.Candidate c = list.get(i);
                shown.append(i + 1).append(". ").append(c.name).append(" (")
                        .append(PhoneNumbers.pretty(c.number)).append(")\n");
                if (i > 0) spoken.append(i == list.size() - 1 ? " and " : ", ");
                spoken.append(c.name);
            }
            shown.append("Which one? Say first, second, or the name.");
            spoken.append(". Which one?");
        }
        return say(shown.toString()).withSpoken(spoken.toString());
    }

    private String describeNumbers(List<ContactResolver.Candidate> list) {
        StringBuilder sb = new StringBuilder(list.get(0).name + " has " + list.size() + " numbers: ");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(i == list.size() - 1 ? " and " : ", ");
            sb.append("number ").append(i + 1).append(" ending ").append(PhoneNumbers.lastDigits(list.get(i).number, 3));
        }
        return sb.append(". Which one?").toString();
    }

    private static List<ContactResolver.Candidate> distinctByName(List<ContactResolver.Candidate> rows) {
        List<ContactResolver.Candidate> out = new ArrayList<ContactResolver.Candidate>();
        for (ContactResolver.Candidate c : rows) {
            boolean seen = false;
            for (ContactResolver.Candidate o : out) {
                if (o.name.equalsIgnoreCase(c.name)) { seen = true; break; }
            }
            if (!seen) out.add(c);
        }
        return out;
    }

    /** Returns a response when it needs to ask something, or null once both networks are settled. */
    private AssistantResponse resolveNetworks() {
        if (provider == null) {
            if (!net.hasPhoneStatePermission() || !has(Manifest.permission.CALL_PHONE)) {
                stage = Stage.AWAIT_PHONE_PERMISSION;
                return AssistantResponse.needPermissions("I need phone permission to see which SIM is on "
                        + "which network and to start the mobile money session.",
                        new String[]{Manifest.permission.READ_PHONE_STATE, Manifest.permission.CALL_PHONE});
            }
            List<NetworkDetectionManager.SimInfo> sims = net.activeSims();
            if (sims.isEmpty()) {
                end(State.FAILED, "I couldn't find an active SIM card.", true, false);
                return AssistantResponse.error("I couldn't find an active SIM card.");
            }
            List<NetworkDetectionManager.SimInfo> known = new ArrayList<NetworkDetectionManager.SimInfo>();
            boolean anyKnown = false;
            for (NetworkDetectionManager.SimInfo s : sims) {
                if (s.network.isKnown()) anyKnown = true;
                if (s.network.isKnown() && (!senderPref.isKnown() || s.network == senderPref)) known.add(s);
            }
            if (known.isEmpty()) {
                if (anyKnown) {
                    String msg = "I don't see a " + senderPref.shortName + " SIM in this phone.";
                    end(State.FAILED, msg, true, false);
                    return AssistantResponse.error(msg);
                }
                if (senderPref.isKnown() && sims.size() == 1) {
                    sim = sims.get(0);
                    provider = providers.get(senderPref);
                } else if (senderPref.isKnown()) {
                    String msg = "I can't tell which SIM is on " + senderPref.shortName
                            + ". Set that SIM as your default for calls and try again.";
                    end(State.FAILED, msg, true, false);
                    return AssistantResponse.error(msg);
                } else {
                    stage = Stage.AWAIT_SENDER_SIM;
                    return say("I can't tell which network your SIM is on. Which service should I use: "
                            + "Airtel, MTN or Zamtel?");
                }
            } else if (known.size() == 1 || senderPref.isKnown()) {
                sim = known.get(0);
                provider = providers.get(sim.network);
                if (sims.size() > 1) carry = carry + "I'll use your " + sim.network.shortName + " SIM. ";
            } else {
                // Several mobile money SIMs and no explicit choice. A loosely named network ("... on Airtel")
                // or a single usable SIM settles it, so the user is only asked when it is genuinely open.
                List<MobileNetwork> nets = new ArrayList<MobileNetwork>();
                java.util.Set<MobileNetwork> usable = new java.util.HashSet<MobileNetwork>();
                for (NetworkDetectionManager.SimInfo s : known) {
                    nets.add(s.network);
                    MobileMoneyProvider p = providers.get(s.network);
                    if (p != null && p.isImplemented()) usable.add(s.network);
                }
                int pick = SimSelector.pickAmongSeveral(nets, senderSoft, usable);
                if (pick >= 0) {
                    sim = known.get(pick);
                    provider = providers.get(sim.network);
                    carry = carry + "I'll use your " + sim.network.shortName + " SIM. ";
                } else {
                    stage = Stage.AWAIT_SENDER_SIM;
                    StringBuilder sb = new StringBuilder("You have more than one mobile money SIM: ");
                    for (int i = 0; i < known.size(); i++) {
                        if (i > 0) sb.append(" and ");
                        sb.append(known.get(i).network.shortName);
                    }
                    return say(sb.append(". Which should I use?").toString());
                }
            }
            if (provider == null || !provider.isImplemented()) {
                String who = provider == null ? "That network" : provider.network().serviceName;
                String msg = who + " isn't supported yet. Only Airtel Money is ready in this version.";
                end(State.FAILED, msg, true, false);
                return AssistantResponse.error(msg);
            }
        }

        if (!balanceMode && !withdrawMode && !bankMode && provider.needsRecipientNetwork() && !recipientNetwork.isKnown()) {
            if (!hintAsked) {
                recipientHint = PhoneNumbers.prefixHint(number);
                hintAsked = true;
            }
            stage = Stage.AWAIT_RECIPIENT_NETWORK;
            if (recipientHint.isKnown()) {
                return say("That number starts like a " + recipientHint.shortName
                        + " number, but numbers can move between networks. Is it on "
                        + recipientHint.shortName + "?");
            }
            return say("Which network is that number on: Airtel, MTN or Zamtel?");
        }
        state.markNetworkConfirmed();
        return null;
    }

    // ------------------------------------------------------------------ cash out at an agent

    private AssistantResponse startWithdraw(String raw) {
        resetTxn();
        withdrawMode = true;
        TransactionIntentParser.WithdrawIntent w = TransactionIntentParser.parseWithdraw(raw);
        agentCode = w.agentCode;
        amount = w.amount;
        senderPref = w.network;
        state.reset();
        return advanceWithdraw();
    }

    private AssistantResponse advanceWithdraw() {
        if (agentCode == null) {
            stage = Stage.AWAIT_AGENT;
            return say("What is the agent's code or number?");
        }
        if (amount == null) {
            stage = Stage.AWAIT_AMOUNT;
            return say("How much do you want to withdraw?");
        }
        AssistantResponse n = resolveNetworks();
        if (n != null) return n;
        if (!provider.supportsWithdraw()) {
            String msg = provider.network().serviceName + " cash out isn't built yet.";
            end(State.FAILED, msg, true, false);
            return AssistantResponse.error(msg);
        }
        if (!UssdAutomationService.isEnabled(app)) return accessibilityPrompt();
        Intent call = buildCallIntent();
        if (call == null) {
            String msg = "I couldn't tell which SIM to dial on. Set the " + provider.network().shortName
                    + " SIM as your default for calls and try again.";
            end(State.FAILED, msg, true, false);
            return AssistantResponse.error(msg);
        }
        flow = new FlowContext(null, amount, MobileNetwork.UNKNOWN);
        flow.agentCode = agentCode;
        session.begin();
        session.startTimer(FIRST_SCREEN_TIMEOUT_MS, ussdTimeout);
        stage = Stage.USSD_RUNNING;
        String text = carry + "Preparing your " + provider.network().serviceName + " cash out of "
                + TransactionConfirmationManager.spokenKwacha(amount) + " at agent " + agentCode
                + ". I'll show you the agent's name, and you'll enter your PIN yourself.";
        carry = "";
        return AssistantResponse.launch(text, call);
    }

    private UssdAction onWithdrawScreen(UssdScreen s) {
        session.logScreen(s);
        if (!session.nextStep()) {
            end(State.FAILED, "The cash out took too many steps, so I stopped. Nothing was withdrawn.", true, true);
            return UssdAction.fail("too many steps");
        }
        session.startTimer(STEP_TIMEOUT_MS, ussdTimeout);
        UssdAction a = provider.decideWithdraw(flow, s);
        switch (a.type) {
            case HALT: {
                stage = Stage.AWAIT_FINAL;
                session.cancelTimer();
                session.startTimer(PIN_STAGE_TIMEOUT_MS, finalTimeout);
                String name = flow.agentName == null ? "unknown" : flow.agentName;
                String net = provider.network().serviceName;
                String card = "CASH OUT READY\n\nAgent: " + name + "\nAgent number: " + agentCode
                        + "\nNetwork: " + net + "\nAmount: K" + amount.stripTrailingZeros().toPlainString()
                        + "\n\nACTION REQUIRED:\nCheck the agent's name. Enter your mobile money PIN on the "
                        + provider.network().shortName + " screen to authorize. Cash out cannot be reversed.";
                String spoken = "Cash out ready. Agent " + name + ", "
                        + TransactionConfirmationManager.spokenKwacha(amount)
                        + ". Check the agent's name, then enter your PIN on the screen. It cannot be reversed.";
                Toast.makeText(app, card, Toast.LENGTH_LONG).show();
                post(AssistantResponse.reply(card).withSpoken(spoken));
                return UssdAction.waitForScreen();
            }
            case FAIL:
                end(State.FAILED, a.reason + (flow != null && flow.amountTyped ? " I did not retry. Check your SMS "
                        + "before trying again." : " Nothing was withdrawn."), true, false);
                return a;
            default:
                return a;
        }
    }

    private AssistantResponse accessibilityPrompt() {
        stage = Stage.AWAIT_ACCESSIBILITY;
        Intent settings = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        String text = carry + "I need the Helper AI USSD service switched on in Accessibility settings. "
                + "I'll open them now. Find Helper AI, turn it on, then come back. If it is greyed out on "
                + "Android 13, open App info for Helper AI, tap the three dots, and choose Allow restricted settings first.";
        carry = "";
        return AssistantResponse.launch(text, settings);
    }

    // ------------------------------------------------------------------ balance check

    private AssistantResponse startBalance(String raw) {
        resetTxn();
        balanceMode = true;
        senderPref = MobileNetwork.fromText(raw);
        state.reset();
        return advanceBalance();
    }

    private AssistantResponse advanceBalance() {
        AssistantResponse n = resolveNetworks();
        if (n != null) return n;
        if (!provider.supportsBalance()) {
            String msg = provider.network().serviceName + " balance check isn't built yet.";
            end(State.FAILED, msg, true, false);
            return AssistantResponse.error(msg);
        }
        if (!UssdAutomationService.isEnabled(app)) return accessibilityPrompt();
        Intent call = buildCallIntent();
        if (call == null) {
            String msg = "I couldn't tell which SIM to dial on. Set the " + provider.network().shortName
                    + " SIM as your default for calls and try again.";
            end(State.FAILED, msg, true, false);
            return AssistantResponse.error(msg);
        }
        flow = new FlowContext(null, null, MobileNetwork.UNKNOWN);
        session.begin();
        session.startTimer(FIRST_SCREEN_TIMEOUT_MS, ussdTimeout);
        stage = Stage.USSD_RUNNING;
        String text = carry + "Checking your " + provider.network().serviceName + " balance. "
                + "You'll need to enter your PIN yourself.";
        carry = "";
        return AssistantResponse.launch(text, call);
    }

    /**
     * Balance screens. Unlike a payment, the service keeps watching after the PIN prompt, but only to read the
     * RESULT screen: anything with an input box (the PIN prompt) is ignored, input fields are never read, and
     * nothing is ever typed there. The balance is shown and spoken but kept out of AI history and memory.
     */
    private UssdAction onBalanceScreen(UssdScreen s) {
        session.logScreen(s);
        if (!session.nextStep()) {
            end(State.FAILED, "The balance check took too many steps, so I stopped.", true, false);
            return UssdAction.fail("too many steps");
        }
        session.startTimer(STEP_TIMEOUT_MS, ussdTimeout);
        UssdAction a = provider.decideBalance(flow, s);
        switch (a.type) {
            case HALT: {
                stage = Stage.AWAIT_BALANCE;
                session.cancelTimer();
                session.startTimer(PIN_STAGE_TIMEOUT_MS, finalTimeout);
                String name = provider.network().serviceName;
                post(AssistantResponse.reply(name + " is asking for your PIN. Enter it yourself on the screen, "
                        + "and I'll read out your balance."));
                return UssdAction.waitForScreen();
            }
            case FAIL:
                end(State.FAILED, a.reason + " Nothing was sent.", true, false);
                return a;
            default:
                return a;
        }
    }

    /**
     * The PIN has been entered by the user. Only a screen WITHOUT an input box is read (the result); the PIN
     * prompt itself is ignored, input fields are never read, and nothing is ever typed here.
     */
    private UssdAction onResultScreen(UssdScreen s) {
        if (s.kind == UssdScreen.Kind.PIN_PROMPT || s.hasInput || s.passwordInput) {
            return UssdAction.waitForScreen();
        }
        session.logScreen(s);
        finishResult(s);
        return UssdAction.waitForScreen();
    }

    private void finishResult(UssdScreen s) {
        String net = provider.network().serviceName;
        java.math.BigDecimal bal = balanceMode ? UssdScreenParser.extractBalance(s.text) : null;
        String one = s.text.replaceAll("\\s+", " ").trim();
        if (one.length() > 280) one = one.substring(0, 280) + "...";
        String shown = net + " says: " + one;
        String spoken = bal != null
                ? "Your " + net + " balance is " + TransactionConfirmationManager.spokenKwacha(bal) + "."
                : net + " says: " + one;
        end(State.COMPLETED, null, false, false);
        post(AssistantResponse.reply(shown).withSpoken(spoken).asSensitive());
    }

    private AssistantResponse startUssd() {
        if (!UssdAutomationService.isEnabled(app)) return accessibilityPrompt();
        Intent call = buildCallIntent();
        if (call == null) {
            String msg = "I couldn't tell which SIM to dial on. Set the " + provider.network().shortName
                    + " SIM as your default for calls and try again.";
            end(State.FAILED, msg, true, false);
            return AssistantResponse.error(msg);
        }
        if (!advanceTo(State.STARTING_USSD)) return internalError();
        flow = new FlowContext(number, amount, recipientNetwork);
        verifyWaits = 0;
        session.begin();
        session.startTimer(FIRST_SCREEN_TIMEOUT_MS, ussdTimeout);
        stage = Stage.USSD_RUNNING;
        String who = contactName != null ? contactName : number;
        String text = carry + "Preparing your " + provider.network().serviceName + " transaction of "
                + TransactionConfirmationManager.spokenKwacha(amount) + " to " + who + ".";
        carry = "";
        return AssistantResponse.launch(text, call);
    }

    private Intent buildCallIntent() {
        if (!has(Manifest.permission.CALL_PHONE)) return null;
        Intent i = new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(provider.dialCode())));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (sim != null && sim.handle != null) {
            i.putExtra(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, sim.handle);
        } else if (net.activeSims().size() > 1) {
            return null; // dual SIM and no way to pick the slot: do not dial on the wrong one
        }
        return i;
    }

    // ------------------------------------------------------------------ USSD screens

    /** Called by the accessibility service for each new USSD screen. Returns what to do with it. */
    public UssdAction onUssdScreen(UssdScreen s) {
        // After the PIN prompt the service only waits for a RESULT screen (one with no input box) to read it out.
        if (session.isActive() && (stage == Stage.AWAIT_BALANCE || stage == Stage.AWAIT_FINAL)) {
            return onResultScreen(s);
        }
        if (balanceMode && session.isActive() && stage == Stage.USSD_RUNNING) return onBalanceScreen(s);
        if (withdrawMode && session.isActive() && stage == Stage.USSD_RUNNING) return onWithdrawScreen(s);
        if (stage != Stage.USSD_RUNNING || !session.isActive() || session.isHalted()) {
            return UssdAction.waitForScreen();
        }
        session.logScreen(s);
        if (!session.nextStep()) {
            return failAction("The USSD session took too many steps, so I stopped.");
        }
        session.startTimer(STEP_TIMEOUT_MS, ussdTimeout);
        if (state.get() == State.STARTING_USSD && !state.transition(State.NAVIGATING_MENU)) {
            return failAction("Internal state error: " + state.lastError());
        }

        UssdAction a = bankMode ? provider.decideBank(flow, s) : provider.decide(flow, s);
        switch (a.type) {
            case SEND_TEXT:
                if (a.step == UssdAction.Step.RECIPIENT && !moveTo(State.ENTERING_RECIPIENT)) {
                    return failAction("Internal state error: " + state.lastError());
                }
                if (a.step == UssdAction.Step.AMOUNT && !moveTo(State.ENTERING_AMOUNT)) {
                    return failAction("Internal state error: " + state.lastError());
                }
                if (a.step == UssdAction.Step.MENU && !moveTo(State.NAVIGATING_MENU)) {
                    return failAction("Internal state error: " + state.lastError());
                }
                return a;
            case VERIFY:
                return verifyNow(s);
            case FAIL:
                return failAction(a.reason);
            default:
                return a;
        }
    }

    private UssdAction verifyNow(UssdScreen s) {
        if (bankMode) return verifyBankNow(s);
        // Interim "please wait" style screens: give the provider a moment instead of cancelling.
        if (s.kind == UssdScreen.Kind.INFO && !s.hasInput
                && UssdScreenParser.extractAmounts(s.text).isEmpty()
                && UssdScreenParser.extractRecipientName(s.text) == null && verifyWaits < 2) {
            verifyWaits++;
            return UssdAction.waitForScreen();
        }
        if (!moveTo(State.VERIFYING_RECIPIENT)) {
            return failAction("Internal state error: " + state.lastError());
        }
        TransactionConfirmationManager.Outcome o = confirm.verify(contactName, number, amount, s.text);
        if (!o.ok()) {
            String why = confirm.explain(o.result, o.providerName, contactName, amount);
            end(State.CANCELLED, "I cancelled the transaction. " + why
                    + " Nothing was sent. If you're sure, give me the phone number instead of the name.",
                    true, false);
            return UssdAction.fail(why);
        }

        // Verified. From here nothing is typed or clicked: the user enters the PIN. Only a result screen is read.
        state.markRecipientVerified();
        state.markAmountVerified();
        if (!state.transition(State.AWAITING_USER_PIN)) {
            return failAction("Safety check refused the PIN stage: " + state.lastError());
        }
        session.cancelTimer();
        session.startTimer(PIN_STAGE_TIMEOUT_MS, finalTimeout);
        stage = Stage.AWAIT_FINAL;

        String card = confirm.buildReadyCard(o.providerName, number, provider.network(), amount);
        String spoken = confirm.buildSpokenPrompt(o.providerName, provider.network(), amount);
        Toast.makeText(app, card, Toast.LENGTH_LONG).show();
        post(AssistantResponse.reply(card).withSpoken(spoken));
        return UssdAction.halt();
    }

    private UssdAction failAction(String reason) {
        String extra = flow != null && flow.amountTyped
                ? " I did not retry. Check your SMS or balance before trying again." : " Nothing was sent.";
        end(State.FAILED, reason + extra, true, false);
        return UssdAction.fail(reason);
    }

    // ------------------------------------------------------------------ ending

    private AssistantResponse cancelByUser() {
        boolean dialog = stage == Stage.USSD_RUNNING || stage == Stage.AWAIT_FINAL || stage == Stage.AWAIT_BALANCE;
        boolean atPin = stage == Stage.AWAIT_FINAL;
        boolean wasBalance = balanceMode;
        boolean wasWithdraw = withdrawMode;
        end(State.CANCELLED, null, false, dialog);
        if (wasBalance) {
            return AssistantResponse.reply("Okay, I've cancelled the balance check and closed the screen.");
        }
        if (wasWithdraw) {
            return AssistantResponse.reply("Okay, I've cancelled the cash out and closed the screen. "
                    + (atPin ? "If you already entered your PIN, check your SMS before trying again." : "Nothing was withdrawn."));
        }
        return AssistantResponse.reply(atPin
                ? "Cancelled. I closed the " + (provider == null ? "provider" : provider.network().shortName)
                + " screen. Don't enter your PIN. If you already did, check your SMS or balance before trying again."
                : "Okay, I've cancelled that transaction.");
    }

    private AssistantResponse completeByUser() {
        state.transition(State.COMPLETED);
        String who = provider.network().shortName;
        session.end();
        stage = Stage.NONE;
        bankMode = false;
        bankIntent = null;
        return AssistantResponse.reply("Okay. I can't see the final result myself, so check the confirmation "
                + "SMS from " + who + " for your receipt.");
    }

    /** Ends the current transaction. {@code message} (if any) is pushed to the user. */
    private void end(State terminal, String message, boolean error, boolean cancelDialog) {
        lastEndedMs = System.currentTimeMillis();
        if (state.isActive()) state.transition(terminal);
        session.end();
        stage = Stage.NONE;
        bankIntent = null;
        bankMode = false;
        balanceMode = false;
        withdrawMode = false;
        if (cancelDialog) UssdAutomationService.requestCancel();
        if (message != null) {
            post(error ? AssistantResponse.error(message) : AssistantResponse.reply(message));
        }
    }

    // ------------------------------------------------------------------ lifecycle hooks

    public void onPermissionsResult(String[] perms, int[] results) {
        boolean all = results != null && results.length > 0;
        if (results != null) for (int r : results) if (r != PackageManager.PERMISSION_GRANTED) all = false;
        if (stage == Stage.AWAIT_CONTACT_PERMISSION) {
            if (all) post(advance());
            else {
                spokenName = null;
                stage = Stage.AWAIT_RECIPIENT;
                post(say("Okay, without contacts access I need the phone number. What is it?"));
            }
        } else if (stage == Stage.AWAIT_PHONE_PERMISSION) {
            if (all) post(advance());
            else end(State.CANCELLED, "I need phone permission to prepare mobile money transactions, "
                    + "so I've cancelled this one.", true, false);
        }
    }

    /** Call from the activity's onResume: continues once the accessibility service has been switched on. */
    public void onAppResumed() {
        if (stage == Stage.AWAIT_ACCESSIBILITY && UssdAutomationService.isEnabled(app)) {
            post(advance());
        }
    }

    // ------------------------------------------------------------------ small helpers

    /** Strict move: only the exact transition the state machine allows. Used while driving USSD. */
    private boolean moveTo(State s) {
        return state.get() == s || state.transition(s);
    }

    /** Pre-USSD pipeline step that may be re-entered after an answer: already there or past it is fine. */
    private boolean advanceTo(State s) {
        return state.get().ordinal() >= s.ordinal() || state.transition(s);
    }

    private boolean has(String permission) {
        return ContextCompat.checkSelfPermission(app, permission) == PackageManager.PERMISSION_GRANTED;
    }

    private AssistantResponse say(String text) {
        String out = carry + text;
        carry = "";
        return AssistantResponse.reply(out);
    }

    private AssistantResponse internalError() {
        String msg = "Something went wrong inside the transaction safety checks, so I stopped. "
                + state.lastError();
        end(State.FAILED, null, true, false);
        return AssistantResponse.error(msg);
    }

    private void post(AssistantResponse r) {
        Listener l = listener;
        if (l != null) {
            l.onMoneyResponse(r);
        } else {
            Toast.makeText(app, r.text, Toast.LENGTH_LONG).show();
        }
    }
}
