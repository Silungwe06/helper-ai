package com.silungwe.helperai.momo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

import org.junit.Test;

/** Recipient network vs source SIM, the SIM selector, and mid-conversation corrections. */
public class NetworkRoutingTest {

    // ------------------------------------------------------------ intent: two independent variables

    @Test
    public void onAirtelIsRecipientNetworkAndOnlyASoftSimHint() {
        TransactionIntent t = TransactionIntentParser.parse("Send 200 to 0966733314 on Airtel.");
        assertNotNull(t);
        assertEquals(0, new BigDecimal("200").compareTo(t.amount));
        assertEquals("0966733314", t.recipientNumber);
        assertEquals(MobileNetwork.AIRTEL, t.recipientNetwork);
        assertEquals(MobileNetwork.UNKNOWN, t.senderNetwork);
        assertTrue(t.recipientNetworkLoose);
    }

    @Test
    public void usingMyAirtelSimIsTheSourceSim() {
        TransactionIntent t = TransactionIntentParser.parse("Send 200 to 0961234567 using my Airtel SIM");
        assertNotNull(t);
        assertEquals(MobileNetwork.AIRTEL, t.senderNetwork);
        assertEquals(MobileNetwork.UNKNOWN, t.recipientNetwork);
        assertFalse(t.recipientNetworkLoose);
    }

    @Test
    public void recipientAirtelWithZamtelSim() {
        TransactionIntent t = TransactionIntentParser.parse("Send 200 to 0961234567 on Airtel using my Zamtel SIM");
        assertNotNull(t);
        assertEquals(MobileNetwork.AIRTEL, t.recipientNetwork);
        assertEquals(MobileNetwork.ZAMTEL, t.senderNetwork);
        assertFalse(t.recipientNetworkLoose);
    }

    @Test
    public void networkThenSimWordIsTheSource() {
        TransactionIntent t = TransactionIntentParser.parse("send 50 to 0961234567 with the airtel sim");
        assertNotNull(t);
        assertEquals(MobileNetwork.AIRTEL, t.senderNetwork);
        assertEquals(MobileNetwork.UNKNOWN, t.recipientNetwork);
    }

    @Test
    public void usingMtnWithoutSimWordIsTheSourceService() {
        // Documented choice: "using X" means pay with X's service. Say "on MTN" for the recipient.
        TransactionIntent t = TransactionIntentParser.parse("Send 100 to 0971234567 using MTN");
        assertNotNull(t);
        assertEquals(MobileNetwork.MTN, t.senderNetwork);
        assertEquals(MobileNetwork.UNKNOWN, t.recipientNetwork);
    }

    @Test
    public void noNetworkMentionedMeansNothingAssumed() {
        TransactionIntent t = TransactionIntentParser.parse("Send 200 to 0961234567.");
        assertNotNull(t);
        assertEquals(MobileNetwork.UNKNOWN, t.recipientNetwork);
        assertEquals(MobileNetwork.UNKNOWN, t.senderNetwork);
        assertFalse(t.recipientNetworkLoose);
    }

    @Test
    public void phoneDigitsAreNeverTheAmount() {
        TransactionIntent t = TransactionIntentParser.parse("send K50 to 0966733314");
        assertEquals(0, new BigDecimal("50").compareTo(t.amount));
        assertEquals("0966733314", t.recipientNumber);
    }

    // ------------------------------------------------------------ SIM selection without redundant questions

    private static Set<MobileNetwork> only(MobileNetwork... n) {
        Set<MobileNetwork> s = EnumSet.noneOf(MobileNetwork.class);
        s.addAll(Arrays.asList(n));
        return s;
    }

    @Test
    public void softAirtelPicksTheAirtelSimInsteadOfAsking() {
        assertEquals(1, SimSelector.pickAmongSeveral(
                Arrays.asList(MobileNetwork.ZAMTEL, MobileNetwork.AIRTEL),
                MobileNetwork.AIRTEL, only(MobileNetwork.AIRTEL)));
    }

    @Test
    public void onlyOneUsableSimIsPickedWithoutAsking() {
        assertEquals(1, SimSelector.pickAmongSeveral(
                Arrays.asList(MobileNetwork.ZAMTEL, MobileNetwork.AIRTEL),
                MobileNetwork.UNKNOWN, only(MobileNetwork.AIRTEL)));
    }

    @Test
    public void softHintForUnusableNetworkFallsBackToTheUsableSim() {
        assertEquals(0, SimSelector.pickAmongSeveral(
                Arrays.asList(MobileNetwork.AIRTEL, MobileNetwork.MTN),
                MobileNetwork.MTN, only(MobileNetwork.AIRTEL)));
    }

    @Test
    public void genuinelyAmbiguousStillAsks() {
        assertEquals(-1, SimSelector.pickAmongSeveral(
                Arrays.asList(MobileNetwork.AIRTEL, MobileNetwork.MTN),
                MobileNetwork.UNKNOWN, only(MobileNetwork.AIRTEL, MobileNetwork.MTN)));
        assertEquals(-1, SimSelector.pickAmongSeveral(
                Arrays.asList(MobileNetwork.AIRTEL, MobileNetwork.AIRTEL),
                MobileNetwork.AIRTEL, only(MobileNetwork.AIRTEL)));
        assertEquals(-1, SimSelector.pickAmongSeveral(
                Arrays.asList(MobileNetwork.ZAMTEL, MobileNetwork.MTN),
                MobileNetwork.UNKNOWN, only()));
    }

    // ------------------------------------------------------------ corrections keep the transaction

    @Test
    public void amountCorrections() {
        assertEquals(0, new BigDecimal("300").compareTo(TransactionUpdates.parse("Actually make it 300.").newAmount));
        assertEquals(0, new BigDecimal("300").compareTo(TransactionUpdates.parse("make it K300").newAmount));
        assertEquals(0, new BigDecimal("150").compareTo(TransactionUpdates.parse("change the amount to 150").newAmount));
        assertEquals(0, new BigDecimal("250").compareTo(TransactionUpdates.parse("no, 250").newAmount));
        assertEquals(0, new BigDecimal("500").compareTo(
                TransactionUpdates.parse("actually make it five hundred kwacha").newAmount));
    }

    @Test
    public void correctionsNeverInventAnAmount() {
        assertNull(TransactionUpdates.parse("actually the second one").newAmount);
        assertNull(TransactionUpdates.parse("no thanks").newAmount);
        assertNull(TransactionUpdates.parse("actually 0966733314").newAmount);
        assertNull(TransactionUpdates.parse("make it airtel").newAmount);
        assertFalse(TransactionUpdates.parse("hello there").any());
    }

    @Test
    public void networkCorrections() {
        assertEquals(MobileNetwork.AIRTEL, TransactionUpdates.parse("Use Airtel.").newSender);
        assertEquals(MobileNetwork.ZAMTEL, TransactionUpdates.parse("use my Zamtel sim").newSender);
        assertEquals(MobileNetwork.AIRTEL, TransactionUpdates.parse("send from airtel").newSender);
        assertEquals(MobileNetwork.MTN, TransactionUpdates.parse("they're on MTN").newRecipientNetwork);
        assertEquals(MobileNetwork.UNKNOWN, TransactionUpdates.parse("they're on MTN").newSender);
    }
}
