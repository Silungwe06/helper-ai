package com.silungwe.helperai.momo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class CashOutAndNamesTest {

    private static final String AMOUNT_SCREEN = "You are about to withdraw from 0573613848\nSHARON MALUNGWE Note: CASHOUT "
            + "CANNOT BE REVERSED.\nEnter AMOUNT\n\nPress 0 for main menu or * for previous menu";

    @Test
    public void withdrawRequestsAreParsed() {
        assertTrue(TransactionIntentParser.isWithdrawRequest("Withdraw 200 kwacha from agent 0573613848"));
        assertFalse(TransactionIntentParser.isWithdrawRequest("send 200 to Sharon"));
        TransactionIntentParser.WithdrawIntent w =
                TransactionIntentParser.parseWithdraw("withdraw 200 kwacha from agent 0573613848");
        assertEquals("0573613848", w.agentCode);
        assertEquals(0, new BigDecimal("200").compareTo(w.amount));
        assertNull(TransactionIntentParser.parseWithdraw("I want to cash out").agentCode);
    }

    @Test
    public void agentNameIsReadFromTheAmountScreen() {
        assertEquals("SHARON MALUNGWE", UssdScreenParser.extractAgentName(AMOUNT_SCREEN));
        assertEquals("0573613848", UssdScreenParser.extractAgentNumber(AMOUNT_SCREEN));
    }

    @Test
    public void airtelWalksTheCashOutMenus() {
        AirtelMoneyProvider p = new AirtelMoneyProvider();
        FlowContext ctx = new FlowContext(null, new BigDecimal("200"), MobileNetwork.UNKNOWN);
        ctx.agentCode = "0573613848";
        String main = "Airtel Money.\n1.Send Money\n2.Get Cash\n3.SoChe,Ikali,Airtime or Data\n6.Account/PIN";
        UssdAction a = p.decideWithdraw(ctx, UssdScreenParser.parse(main, true, false));
        assertEquals("2", a.value);
        a = p.decideWithdraw(ctx, UssdScreenParser.parse(
                "Airtel Money Cash Out Service. Select:\n1.Airtel Agent\n2.Other Agent", true, false));
        assertEquals("1", a.value);
        a = p.decideWithdraw(ctx, UssdScreenParser.parse(
                "Enter Agent Code/Number\n\nPress 0 for main menu or * for previous menu", true, false));
        assertEquals("0573613848", a.value);
        a = p.decideWithdraw(ctx, UssdScreenParser.parse(AMOUNT_SCREEN, true, false));
        assertEquals(UssdAction.Type.SEND_TEXT, a.type);
        assertEquals("200", a.value);
        assertEquals("SHARON MALUNGWE", ctx.agentName);
        a = p.decideWithdraw(ctx, UssdScreenParser.parse("Please Enter PIN", true, true));
        assertEquals(UssdAction.Type.HALT, a.type);
    }

    @Test
    public void wrongAgentNumberCancels() {
        AirtelMoneyProvider p = new AirtelMoneyProvider();
        FlowContext ctx = new FlowContext(null, new BigDecimal("200"), MobileNetwork.UNKNOWN);
        ctx.agentCode = "0971111111";
        ctx.phase = FlowContext.Phase.W_AMOUNT;
        assertEquals(UssdAction.Type.FAIL,
                p.decideWithdraw(ctx, UssdScreenParser.parse(AMOUNT_SCREEN, true, false)).type);
    }

    @Test
    public void pleaseWaitScreensDoNotCauseErrors() {
        AirtelMoneyProvider p = new AirtelMoneyProvider();
        FlowContext ctx = new FlowContext(null, null, MobileNetwork.UNKNOWN);
        ctx.phase = FlowContext.Phase.BAL_PIN;
        assertEquals(UssdAction.Type.WAIT,
                p.decideBalance(ctx, UssdScreenParser.parse("Please wait...", false, false)).type);
    }

    @Test
    public void misheardNamesStillMatchAndAreListed() {
        List<ContactResolver.Candidate> rows = new ArrayList<ContactResolver.Candidate>();
        rows.add(new ContactResolver.Candidate("Paul Chanda", "0977000001"));
        rows.add(new ContactResolver.Candidate("Paul Chandwe", "0977000002"));
        rows.add(new ContactResolver.Candidate("Mary Banda", "0977000003"));
        List<ContactResolver.Candidate> out = ContactResolver.fuzzyRank("Paul Chand", rows);
        assertEquals(2, out.size());
        assertEquals("Paul Chanda", out.get(0).name);
        assertFalse(out.get(0).exact);

        out = ContactResolver.fuzzyRank("paul chanda", rows);
        assertEquals("Paul Chanda", out.get(0).name);
        assertTrue(out.get(0).exact);
    }

    @Test
    public void speechSlipsAreFixed() {
        assertEquals("send 100 kwacha to Sharon on airtel", SpeechFixer.fix("sand 100 quacha to Sharon on air tel"));
        assertEquals("check my balance", SpeechFixer.fix("check my ballance"));
        assertEquals("send 100 to Paul", SpeechFixer.fix("send 100 two Paul"));
    }
}
