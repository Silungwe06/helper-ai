package com.silungwe.helperai.momo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.math.BigDecimal;

import org.junit.Test;

public class MomoCoreTest {

    // ---------------------------------------------------------------- intent parsing

    @Test
    public void sendAmountToName() {
        TransactionIntent t = TransactionIntentParser.parse("Send 150 kwacha to Sharon.");
        assertNotNull(t);
        assertEquals(0, new BigDecimal("150").compareTo(t.amount));
        assertEquals("Sharon", t.recipientName);
        assertNull(t.recipientNumber);
    }

    @Test
    public void sendKPrefixToNumber() {
        TransactionIntent t = TransactionIntentParser.parse("Send K200 to 0971234567");
        assertNotNull(t);
        assertEquals(0, new BigDecimal("200").compareTo(t.amount));
        assertEquals("0971234567", t.recipientNumber);
        assertNull(t.recipientName);
    }

    @Test
    public void numberDigitsAreNotTheAmount() {
        TransactionIntent t = TransactionIntentParser.parse("send money to 097 123 4567");
        assertNotNull(t);
        assertNull(t.amount);
        assertEquals("0971234567", t.recipientNumber);
    }

    @Test
    public void internationalFormatNormalised() {
        TransactionIntent t = TransactionIntentParser.parse("send 50 to +260 97 7123456");
        assertNotNull(t);
        assertEquals("0977123456", t.recipientNumber);
    }

    @Test
    public void missingAmount() {
        TransactionIntent t = TransactionIntentParser.parse("Send money to John");
        assertNotNull(t);
        assertNull(t.amount);
        assertEquals("John", t.recipientName);
    }

    @Test
    public void payToThisNumber() {
        TransactionIntent t = TransactionIntentParser.parse("Pay 500 to this number");
        assertNotNull(t);
        assertEquals(TransactionIntent.Type.PAY, t.type);
        assertEquals(0, new BigDecimal("500").compareTo(t.amount));
        assertNull(t.recipientName);
        assertNull(t.recipientNumber);
    }

    @Test
    public void someoneOnMtn() {
        TransactionIntent t = TransactionIntentParser.parse("I want to send money to someone on MTN");
        assertNotNull(t);
        assertNull(t.recipientName);
        assertNull(t.amount);
        assertEquals(MobileNetwork.MTN, t.recipientNetwork);
    }

    @Test
    public void senderAndRecipientNetworks() {
        TransactionIntent t = TransactionIntentParser.parse("send 100 to peter on mtn using airtel money");
        assertNotNull(t);
        assertEquals("Peter", t.recipientName);
        assertEquals(MobileNetwork.MTN, t.recipientNetwork);
        assertEquals(MobileNetwork.AIRTEL, t.senderNetwork);
    }

    @Test
    public void spokenWordsAmount() {
        TransactionIntent t = TransactionIntentParser.parse("send one hundred and fifty kwacha to sharon");
        assertNotNull(t);
        assertEquals(0, new BigDecimal("150").compareTo(t.amount));
        assertEquals("Sharon", t.recipientName);
    }

    @Test
    public void notMoneyRequests() {
        assertNull(TransactionIntentParser.parse("send a message to John"));
        assertNull(TransactionIntentParser.parse("what time is it"));
        assertNull(TransactionIntentParser.parse("pay attention"));
        assertNull(TransactionIntentParser.parse("send 5 pictures to john"));
    }

    @Test
    public void amountAnswers() {
        assertEquals(0, new BigDecimal("150").compareTo(TransactionIntentParser.parseAmountAnswer("150")));
        assertEquals(0, new BigDecimal("150").compareTo(TransactionIntentParser.parseAmountAnswer("K150")));
        assertEquals(0, new BigDecimal("100").compareTo(TransactionIntentParser.parseAmountAnswer("one hundred kwacha")));
        assertEquals(0, new BigDecimal("1000").compareTo(TransactionIntentParser.parseAmountAnswer("1,000")));
        assertNull(TransactionIntentParser.parseAmountAnswer("not sure"));
    }

    @Test
    public void pinIsRecognisedAndAmountIsNot() {
        assertTrue(TransactionIntentParser.looksLikePin("1234"));
        assertTrue(TransactionIntentParser.looksLikePin("my pin is 4821"));
        assertFalse(TransactionIntentParser.looksLikePin("send 1000 to sharon"));
        assertFalse(TransactionIntentParser.looksLikePin("150"));
    }

    @Test
    public void yesNoCancel() {
        assertTrue(TransactionIntentParser.isYes("Yes please"));
        assertTrue(TransactionIntentParser.isNo("no that's wrong"));
        assertTrue(TransactionIntentParser.isCancel("cancel the transaction"));
        assertFalse(TransactionIntentParser.isCancel("send 100 to sharon"));
    }

    // ---------------------------------------------------------------- numbers

    @Test
    public void numberNormalisationAndHints() {
        assertEquals("0977123456", PhoneNumbers.normalize("260977123456"));
        assertEquals("0977123456", PhoneNumbers.normalize("977123456"));
        assertNull(PhoneNumbers.normalize("0211123456"));
        assertEquals(MobileNetwork.AIRTEL, PhoneNumbers.prefixHint("0977123456"));
        assertEquals(MobileNetwork.MTN, PhoneNumbers.prefixHint("0965123456"));
        assertEquals(MobileNetwork.ZAMTEL, PhoneNumbers.prefixHint("0955123456"));
        assertEquals(MobileNetwork.UNKNOWN, PhoneNumbers.prefixHint("0985123456"));
    }

    // ---------------------------------------------------------------- screen parsing

    private static final String MAIN_MENU = "1. Send Money\n2. Get Cash\n3. SoChe, Ikali, Airtime or Data\n"
            + "4. Make Payment\n5. Na Sova Loans\n6. Account/PIN\n7. Savings/Insure\n8. Airtel Money Pay\n9. Learn More";

    @Test
    public void mainMenuIsMenuNotPinEvenThoughItMentionsPin() {
        UssdScreen s = UssdScreenParser.parse(MAIN_MENU, false, false);
        assertEquals(UssdScreen.Kind.MENU, s.kind);
        assertEquals(9, s.options.size());
        assertEquals(1, s.find("send money").number);
    }

    @Test
    public void pinPromptDetected() {
        assertEquals(UssdScreen.Kind.PIN_PROMPT,
                UssdScreenParser.parse("Send K150 to SHARON NALUNGWE. Enter PIN:", true, false).kind);
        assertEquals(UssdScreen.Kind.PIN_PROMPT,
                UssdScreenParser.parse("Enter value", true, true).kind); // password-type input
    }

    @Test
    public void promptsAndErrors() {
        assertEquals(UssdScreen.Kind.PROMPT_NUMBER,
                UssdScreenParser.parse("Enter Mobile Number", true, false).kind);
        assertEquals(UssdScreen.Kind.PROMPT_AMOUNT,
                UssdScreenParser.parse("Enter Amount", true, false).kind);
        assertEquals(UssdScreen.Kind.ERROR,
                UssdScreenParser.parse("Invalid mobile number. Try again.", false, false).kind);
    }

    @Test
    public void nameExtraction() {
        assertEquals("SHARON NALUNGWE",
                UssdScreenParser.extractRecipientName("Send K150 to SHARON NALUNGWE 0977123456. Enter PIN"));
        assertEquals("Sharon Nalungwe",
                UssdScreenParser.extractRecipientName("Name: Sharon Nalungwe\nAmount: K150"));
        assertNull(UssdScreenParser.extractRecipientName("Enter PIN to confirm"));
    }

    // ---------------------------------------------------------------- Airtel flow

    @Test
    public void airtelFlowFollowsLabelsToTheVerifyStep() {
        AirtelMoneyProvider p = new AirtelMoneyProvider();
        FlowContext ctx = new FlowContext("0977123456", new BigDecimal("150"), MobileNetwork.AIRTEL);

        UssdAction a = p.decide(ctx, UssdScreenParser.parse(MAIN_MENU, false, false));
        assertEquals(UssdAction.Type.SEND_TEXT, a.type);
        assertEquals("1", a.value);

        a = p.decide(ctx, UssdScreenParser.parse(
                "1. Airtel Customers\n2. Other networks\n3. Other Country\n4. Banks\n5. Reverse Transaction",
                false, false));
        assertEquals("1", a.value);

        a = p.decide(ctx, UssdScreenParser.parse("1. Enter Number\n2. To Favorites", false, false));
        assertEquals("1", a.value);

        a = p.decide(ctx, UssdScreenParser.parse("Enter Mobile Number", true, false));
        assertEquals("0977123456", a.value);
        assertEquals(UssdAction.Step.RECIPIENT, a.step);

        a = p.decide(ctx, UssdScreenParser.parse("Enter Amount", true, false));
        assertEquals("150", a.value);
        assertEquals(UssdAction.Step.AMOUNT, a.step);

        a = p.decide(ctx, UssdScreenParser.parse("Send K150 to SHARON NALUNGWE 0977123456. Enter PIN:", true, false));
        assertEquals(UssdAction.Type.VERIFY, a.type);
    }

    @Test
    public void otherNetworkRecipientUsesOtherNetworksMenu() {
        AirtelMoneyProvider p = new AirtelMoneyProvider();
        FlowContext ctx = new FlowContext("0965123456", new BigDecimal("20"), MobileNetwork.MTN);
        p.decide(ctx, UssdScreenParser.parse(MAIN_MENU, false, false));
        UssdAction a = p.decide(ctx, UssdScreenParser.parse(
                "1. Airtel Customers\n2. Other networks\n3. Other Country", false, false));
        assertEquals("2", a.value);
        a = p.decide(ctx, UssdScreenParser.parse("1. Zamtel\n2. MTN", false, false));
        assertEquals("2", a.value);
    }

    @Test
    public void missingMenuLabelFailsInsteadOfGuessing() {
        AirtelMoneyProvider p = new AirtelMoneyProvider();
        FlowContext ctx = new FlowContext("0977123456", new BigDecimal("150"), MobileNetwork.AIRTEL);
        UssdAction a = p.decide(ctx, UssdScreenParser.parse("1. Balance\n2. Mini statement", false, false));
        assertEquals(UssdAction.Type.FAIL, a.type);
    }

    @Test
    public void earlyPinPromptIsRefused() {
        AirtelMoneyProvider p = new AirtelMoneyProvider();
        FlowContext ctx = new FlowContext("0977123456", new BigDecimal("150"), MobileNetwork.AIRTEL);
        UssdAction a = p.decide(ctx, UssdScreenParser.parse("Enter PIN", true, false));
        assertEquals(UssdAction.Type.FAIL, a.type);
    }

    @Test
    public void amountIsNeverTypedTwice() {
        AirtelMoneyProvider p = new AirtelMoneyProvider();
        FlowContext ctx = new FlowContext("0977123456", new BigDecimal("150"), MobileNetwork.AIRTEL);
        ctx.phase = FlowContext.Phase.AMOUNT;
        assertEquals(UssdAction.Type.SEND_TEXT, p.decide(ctx, UssdScreenParser.parse("Enter Amount", true, false)).type);
        ctx.phase = FlowContext.Phase.AMOUNT; // simulate a re-prompt
        assertEquals(UssdAction.Type.FAIL, p.decide(ctx, UssdScreenParser.parse("Enter Amount", true, false)).type);
    }

    // ---------------------------------------------------------------- verification

    private final TransactionConfirmationManager confirm = new TransactionConfirmationManager();
    private static final String READY = "Send K150 to SHARON NALUNGWE 0977123456. Enter PIN:";

    @Test
    public void verificationPassesForMatchingContact() {
        TransactionConfirmationManager.Outcome o =
                confirm.verify("Sharon Nalungwe", "0977123456", new BigDecimal("150"), READY);
        assertTrue(o.ok());
        assertEquals("SHARON NALUNGWE", o.providerName);
    }

    @Test
    public void verificationRejectsWrongNameAmountNumber() {
        assertEquals(TransactionConfirmationManager.Result.NAME_MISMATCH,
                confirm.verify("Sharon Banda", "0977123456", new BigDecimal("150"), READY).result);
        assertEquals(TransactionConfirmationManager.Result.AMOUNT_MISMATCH,
                confirm.verify("Sharon Nalungwe", "0977123456", new BigDecimal("100"), READY).result);
        assertEquals(TransactionConfirmationManager.Result.NUMBER_MISMATCH,
                confirm.verify("Sharon Nalungwe", "0971111111", new BigDecimal("150"), READY).result);
    }

    @Test
    public void verificationRequiresAProviderName() {
        assertEquals(TransactionConfirmationManager.Result.NAME_NOT_SHOWN,
                confirm.verify(null, "0977123456", new BigDecimal("150"), "Send K150. Enter PIN:").result);
    }

    @Test
    public void bareNumberShowsProviderNameForReview() {
        TransactionConfirmationManager.Outcome o =
                confirm.verify(null, "0977123456", new BigDecimal("150"), READY);
        assertTrue(o.ok());
    }

    // ---------------------------------------------------------------- state machine

    @Test
    public void happyPathReachesPinOnlyWhenVerified() {
        TransactionStateManager s = new TransactionStateManager();
        TransactionStateManager.State[] path = {
                TransactionStateManager.State.IDENTIFYING_RECIPIENT, TransactionStateManager.State.RESOLVING_NETWORK,
                TransactionStateManager.State.REQUESTING_AMOUNT, TransactionStateManager.State.STARTING_USSD,
                TransactionStateManager.State.NAVIGATING_MENU, TransactionStateManager.State.ENTERING_RECIPIENT,
                TransactionStateManager.State.ENTERING_AMOUNT, TransactionStateManager.State.VERIFYING_RECIPIENT};
        for (TransactionStateManager.State st : path) assertTrue(s.transition(st));
        assertFalse(s.transition(TransactionStateManager.State.AWAITING_USER_PIN)); // nothing verified yet
        s.markRecipientVerified();
        s.markAmountVerified();
        assertFalse(s.transition(TransactionStateManager.State.AWAITING_USER_PIN)); // network not confirmed
        s.markNetworkConfirmed();
        assertTrue(s.transition(TransactionStateManager.State.AWAITING_USER_PIN));
        assertTrue(s.transition(TransactionStateManager.State.COMPLETED));
    }

    @Test
    public void cannotSkipStraightToPin() {
        TransactionStateManager s = new TransactionStateManager();
        s.markRecipientVerified();
        s.markAmountVerified();
        s.markNetworkConfirmed();
        assertFalse(s.transition(TransactionStateManager.State.AWAITING_USER_PIN));
        assertTrue(s.transition(TransactionStateManager.State.IDENTIFYING_RECIPIENT));
        assertFalse(s.transition(TransactionStateManager.State.AWAITING_USER_PIN));
        assertFalse(s.transition(TransactionStateManager.State.ENTERING_AMOUNT));
    }

    @Test
    public void failedAndCancelledAreTerminalAndResetClearsFlags() {
        TransactionStateManager s = new TransactionStateManager();
        s.transition(TransactionStateManager.State.IDENTIFYING_RECIPIENT);
        assertTrue(s.transition(TransactionStateManager.State.CANCELLED));
        assertTrue(s.isTerminal());
        assertFalse(s.transition(TransactionStateManager.State.IDENTIFYING_RECIPIENT));
        s.markRecipientVerified();
        s.reset();
        assertFalse(s.canAuthorize());
        assertEquals(TransactionStateManager.State.IDLE, s.get());
    }

    @Test
    public void readyCardMatchesTheRequiredLayout() {
        String card = confirm.buildReadyCard("Sharon Nalungwe", "0977123456", MobileNetwork.AIRTEL, new BigDecimal("150.00"));
        assertTrue(card.startsWith("TRANSACTION READY"));
        assertTrue(card.contains("Recipient: Sharon Nalungwe"));
        assertTrue(card.contains("Network: Airtel Money"));
        assertTrue(card.contains("Amount: K150\n"));
        assertTrue(card.contains("Enter your mobile money PIN to authorize."));
    }

    @Test
    public void operatorClassification() {
        assertEquals(MobileNetwork.AIRTEL, OperatorClassifier.classify("64501", "x"));
        assertEquals(MobileNetwork.MTN, OperatorClassifier.classify("64502", null));
        assertEquals(MobileNetwork.ZAMTEL, OperatorClassifier.classify("64503", ""));
        assertEquals(MobileNetwork.AIRTEL, OperatorClassifier.classify("", "Airtel ZM"));
        assertEquals(MobileNetwork.UNKNOWN, OperatorClassifier.classify("40410", "Airtel India x"));
    }
}
