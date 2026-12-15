package com.silungwe.helperai.momo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.math.BigDecimal;

import org.junit.Test;

/** The bank-transfer USSD walk, the summary verification, and the "Redirecting..." regression. */
public class BankFlowTest {

    private static final String SUMMARY = "Pay ZMW 50 to Zanaco\nNo: 4590800100181\nELISHA SILUNGWE\n"
            + "Charges ZMW 2.5\nTerms and Conditions Apply.\nEnter PIN to confirm.";

    private final BankDirectory dir = BankDirectory.defaults();
    private final AirtelMoneyProvider p = new AirtelMoneyProvider();

    private FlowContext ctx(String bankId, String account, String amount) {
        FlowContext c = new FlowContext(account, new BigDecimal(amount), MobileNetwork.UNKNOWN);
        c.bank = dir.byId(bankId);
        c.bankDirectory = dir;
        return c;
    }

    private static UssdScreen menu(String text) {
        return UssdScreenParser.parse(text, true, false);
    }

    // ------------------------------------------------------------ regression: the screenshot

    @Test
    public void redirectingScreenIsWaitedOutNotTreatedAsAnError() {
        FlowContext c = new FlowContext("0966733314", new BigDecimal("20"), MobileNetwork.MTN);
        c.phase = FlowContext.Phase.NETWORK_PICK;
        UssdAction a = p.decide(c, UssdScreenParser.parse("Airtel Message\nRedirecting...", false, false));
        assertEquals(UssdAction.Type.WAIT, a.type);
        assertEquals(FlowContext.Phase.NETWORK_PICK, c.phase);   // nothing was pressed or advanced
    }

    @Test
    public void redirectingAfterSendMoneyAlsoWaits() {
        FlowContext c = new FlowContext("0961234567", new BigDecimal("20"), MobileNetwork.AIRTEL);
        c.phase = FlowContext.Phase.SEND_TARGET;
        assertEquals(UssdAction.Type.WAIT,
                p.decide(c, UssdScreenParser.parse("Please wait...", false, false)).type);
    }

    // ------------------------------------------------------------ the walk

    @Test
    public void walksToTheSummaryAndStopsForVerification() {
        FlowContext c = ctx("ZANACO", "4590800100181", "50");

        UssdAction a = p.decideBank(c, menu("Airtel Money\n1. Send Money\n2. Airtime"));
        assertEquals("1", a.value);

        a = p.decideBank(c, menu("Send Money\n1. Airtel Customers\n2. Other Networks\n3. Withdraw\n4. Banks"));
        assertEquals("4", a.value);

        a = p.decideBank(c, menu("Banks\n1. Transfer to Bank\n2. E-Wallets"));
        assertEquals("1", a.value);

        // Zanaco is not on page 1: turn the page instead of guessing.
        a = p.decideBank(c, menu("Select Bank\n1. Absa\n2. Stanbic\nn. Next"));
        assertEquals("n", a.value);

        // On page 2 Zanaco has a different number; the live number is used.
        a = p.decideBank(c, menu("Select Bank\n12. FNB\n13. Zanaco\nb. Back"));
        assertEquals("13", a.value);

        a = p.decideBank(c, UssdScreenParser.parse("Enter Account Number", true, false));
        assertEquals("4590800100181", a.value);
        assertEquals(UssdAction.Step.RECIPIENT, a.step);

        a = p.decideBank(c, UssdScreenParser.parse("Enter Amount", true, false));
        assertEquals("50", a.value);
        assertEquals(UssdAction.Step.AMOUNT, a.step);

        a = p.decideBank(c, UssdScreenParser.parse(SUMMARY, true, true));
        assertEquals(UssdAction.Type.VERIFY, a.type);   // never types at the PIN prompt
    }

    @Test
    public void bankMissingFromEveryPageStopsWithoutSending() {
        FlowContext c = ctx("FNB_ZAMBIA", "123456789", "50");
        c.phase = FlowContext.Phase.B_PICK;
        UssdAction a = p.decideBank(c, menu("Select Bank\n1. Absa\n2. Zanaco\nb. Back"));
        assertEquals(UssdAction.Type.FAIL, a.type);
        assertTrue(a.reason.contains("isn't on Airtel's bank list"));
    }

    @Test
    public void neverPagesForever() {
        FlowContext c = ctx("FNB_ZAMBIA", "123456789", "50");
        c.phase = FlowContext.Phase.B_PICK;
        UssdAction last = null;
        for (int i = 0; i < 10; i++) last = p.decideBank(c, menu("Select Bank\n1. Absa\n2. Stanbic\nn. Next"));
        assertEquals(UssdAction.Type.FAIL, last.type);
    }

    @Test
    public void pinPromptBeforeTheSummaryStopsTheRun() {
        FlowContext c = ctx("ZANACO", "4590800100181", "50");
        c.phase = FlowContext.Phase.B_ACCOUNT;
        UssdAction a = p.decideBank(c, UssdScreenParser.parse("Enter your PIN", true, true));
        assertEquals(UssdAction.Type.FAIL, a.type);
    }

    @Test
    public void accountAndAmountAreTypedOnlyOnce() {
        FlowContext c = ctx("ZANACO", "4590800100181", "50");
        c.phase = FlowContext.Phase.B_ACCOUNT;
        assertEquals(UssdAction.Type.SEND_TEXT, p.decideBank(c, UssdScreenParser.parse("Enter Account Number", true, false)).type);
        c.phase = FlowContext.Phase.B_ACCOUNT;   // the prompt appears again
        assertEquals(UssdAction.Type.FAIL, p.decideBank(c, UssdScreenParser.parse("Enter Account Number", true, false)).type);
    }

    @Test
    public void providerAdvertisesBankSupportOnlyForAirtel() {
        assertTrue(p.supportsBank());
    }

    // ------------------------------------------------------------ summary verification

    private BankSummaryVerifier.Outcome check(String bankId, String account, String amount, String text) {
        return BankSummaryVerifier.verify(dir, dir.byId(bankId), account, new BigDecimal(amount), text);
    }

    @Test
    public void specSummaryIsReadAndVerified() {
        BankSummaryVerifier.Outcome o = check("ZANACO", "4590800100181", "50", SUMMARY);
        assertTrue(o.ok());
        assertEquals("ELISHA SILUNGWE", o.holderName);
        assertEquals("4590800100181", o.accountShown);
        assertEquals("Zanaco", o.bankLabel);
        assertEquals(0, new BigDecimal("2.5").compareTo(o.fee));
        String card = BankSummaryVerifier.card(o, "Zanaco", new BigDecimal("50"));
        assertTrue(card.contains("Account holder: ELISHA SILUNGWE"));
        assertTrue(card.contains("Fee: K2.5"));
        assertTrue(BankSummaryVerifier.spoken(o, "Zanaco", new BigDecimal("50")).contains("enter your Airtel Money PIN yourself"));
    }

    @Test
    public void anyMismatchCancelsTheRun() {
        assertEquals(BankSummaryVerifier.Result.AMOUNT_MISMATCH,
                check("ZANACO", "4590800100181", "500", SUMMARY).result);
        assertEquals(BankSummaryVerifier.Result.BANK_MISMATCH,
                check("ABSA_BANK_ZAMBIA", "4590800100181", "50", SUMMARY).result);
        assertEquals(BankSummaryVerifier.Result.ACCOUNT_MISMATCH,
                check("ZANACO", "4590800100182", "50", SUMMARY).result);
        assertEquals(BankSummaryVerifier.Result.AMOUNT_NOT_SHOWN,
                check("ZANACO", "4590800100181", "50", "Enter PIN to confirm.").result);
    }

    @Test
    public void missingHolderNameIsNotAcceptable() {
        String noName = "Pay ZMW 50 to Zanaco\nNo: 4590800100181\nCharges ZMW 2.5\nEnter PIN to confirm.";
        assertEquals(BankSummaryVerifier.Result.NAME_NOT_SHOWN, check("ZANACO", "4590800100181", "50", noName).result);
    }

    @Test
    public void missingFeeIsReportedNotInvented() {
        String noFee = "Pay ZMW 50 to Zanaco\nNo: 4590800100181\nELISHA SILUNGWE\nEnter PIN to confirm.";
        BankSummaryVerifier.Outcome o = check("ZANACO", "4590800100181", "50", noFee);
        assertTrue(o.ok());
        assertNull(o.fee);
        assertTrue(BankSummaryVerifier.spoken(o, "Zanaco", new BigDecimal("50")).contains("couldn't see a fee"));
    }

    @Test
    public void thousandsSeparatorsAndSingleLineScreensAreRead() {
        String big = "Pay ZMW 1,000 to Absa No: 123456789 JOHN PHIRI Charges ZMW 10 Enter PIN to confirm.";
        BankSummaryVerifier.Outcome o = check("ABSA_BANK_ZAMBIA", "123456789", "1000", big);
        assertNotNull(o);
        assertTrue(o.ok());
        assertEquals("JOHN PHIRI", o.holderName);
    }
}
