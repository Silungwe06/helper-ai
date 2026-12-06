package com.silungwe.helperai.momo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.math.BigDecimal;

import org.junit.Test;

public class BalanceFlowTest {

    private static final String MAIN_MENU = "Airtel Money.\n1.Send Money\n2.Get Cash\n3.SoChe,Ikali,Airtime or Data\n"
            + "4.Make Payment\n5.Na Sova Loans\n6.Account/PIN\n7.Savings/Insure\n8.Airtel Money Pay\n9.Learn More";
    private static final String ACCOUNT_MENU = "Select:\n1.My PIN\n2.Check Balance\n3.Salary Wallet\n4.Favourites\n"
            + "5.Airtel Money Pay\n6.Statements\n7.Reverse Transaction\n8.My Merchant Approvals\n\n"
            + "Press 0 for main menu or * for\n# Next";

    @Test
    public void balanceRequestsAreRecognised() {
        assertTrue(TransactionIntentParser.isBalanceRequest("Check my balance"));
        assertTrue(TransactionIntentParser.isBalanceRequest("What is my Airtel Money balance?"));
        assertTrue(TransactionIntentParser.isBalanceRequest("how much money do I have"));
        assertFalse(TransactionIntentParser.isBalanceRequest("Send 100 kwacha to Sharon"));
        assertFalse(TransactionIntentParser.isBalanceRequest("tell me a joke"));
    }

    @Test
    public void balanceIsExtractedFromResultScreen() {
        assertEquals(0, new BigDecimal("150.50").compareTo(
                UssdScreenParser.extractBalance("Your balance is K150.50. Thank you")));
        assertEquals(0, new BigDecimal("1200.00").compareTo(
                UssdScreenParser.extractBalance("Balance: ZMW 1,200.00")));
        assertNull(UssdScreenParser.extractBalance("Request received. You will get an SMS."));
    }

    @Test
    public void airtelWalksToThePinPromptAndHalts() {
        AirtelMoneyProvider p = new AirtelMoneyProvider();
        FlowContext ctx = new FlowContext(null, null, MobileNetwork.UNKNOWN);

        UssdAction a = p.decideBalance(ctx, UssdScreenParser.parse(MAIN_MENU, true, false));
        assertEquals(UssdAction.Type.SEND_TEXT, a.type);
        assertEquals("6", a.value);

        a = p.decideBalance(ctx, UssdScreenParser.parse(ACCOUNT_MENU, true, false));
        assertEquals(UssdAction.Type.SEND_TEXT, a.type);
        assertEquals("2", a.value);

        a = p.decideBalance(ctx, UssdScreenParser.parse("Please Enter PIN", true, true));
        assertEquals(UssdAction.Type.HALT, a.type);
    }

    @Test
    public void earlyPinPromptStopsTheBalanceCheck() {
        AirtelMoneyProvider p = new AirtelMoneyProvider();
        FlowContext ctx = new FlowContext(null, null, MobileNetwork.UNKNOWN);
        UssdAction a = p.decideBalance(ctx, UssdScreenParser.parse("Please Enter PIN", true, true));
        assertEquals(UssdAction.Type.FAIL, a.type);
    }
}
