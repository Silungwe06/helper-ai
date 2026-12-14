package com.silungwe.helperai.momo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.math.BigDecimal;

import org.junit.Test;

/** Part 3/4: route selection from (source SIM, destination type, recipient network). */
public class TransactionRouterTest {

    private static TransactionRouter.Route r(MobileNetwork src, TransactionRouter.Destination d, MobileNetwork rec) {
        return TransactionRouter.route(src, d, rec);
    }

    @Test
    public void airtelToAirtel() {
        TransactionRouter.Route x = r(MobileNetwork.AIRTEL, TransactionRouter.Destination.MOBILE_MONEY, MobileNetwork.AIRTEL);
        assertTrue(x.supported);
        assertTrue(x.liveDriverBuilt);
        assertEquals("Send Money", x.steps.get(0));
        assertEquals("Airtel Customers", x.steps.get(1));
    }

    @Test
    public void airtelToMtnAndZamtelGoThroughOtherNetworksAndMobileAccount() {
        for (MobileNetwork n : new MobileNetwork[]{MobileNetwork.MTN, MobileNetwork.ZAMTEL}) {
            TransactionRouter.Route x = r(MobileNetwork.AIRTEL, TransactionRouter.Destination.MOBILE_MONEY, n);
            assertTrue(x.supported);
            assertEquals("Other Networks", x.steps.get(1));
            assertEquals("Mobile Account", x.steps.get(2));
            assertTrue(x.steps.get(3).contains(n.shortName));
        }
    }

    @Test
    public void bankRouteIsReferenceOnlyAndHasNoLiveDriverYet() {
        TransactionRouter.Route x = r(MobileNetwork.AIRTEL, TransactionRouter.Destination.BANK, MobileNetwork.UNKNOWN);
        assertTrue(x.supported);
        assertFalse(x.liveDriverBuilt);
        assertFalse(x.verifiedLive);
        assertEquals("Banks", x.steps.get(1));
        assertEquals("Transfer to Bank", x.steps.get(2));
        assertTrue(x.steps.get(3).contains("live list"));   // never a hard-coded bank number
    }

    @Test
    public void eWalletRoute() {
        TransactionRouter.Route x = r(MobileNetwork.AIRTEL, TransactionRouter.Destination.EWALLET, MobileNetwork.UNKNOWN);
        assertEquals("E-Wallets", x.steps.get(2));
        assertFalse(x.liveDriverBuilt);
    }

    @Test
    public void otherSourcesAndUnknownRecipientsAreNotRoutedBlindly() {
        assertFalse(r(MobileNetwork.MTN, TransactionRouter.Destination.MOBILE_MONEY, MobileNetwork.AIRTEL).supported);
        assertFalse(r(MobileNetwork.UNKNOWN, TransactionRouter.Destination.BANK, MobileNetwork.UNKNOWN).supported);
        assertFalse(r(MobileNetwork.AIRTEL, TransactionRouter.Destination.MOBILE_MONEY, MobileNetwork.UNKNOWN).supported);
    }

    // ------------------------------------------------------------ the provider follows the live menus

    @Test
    public void providerPassesThroughMobileAccountThenPicksTheOperatorFromTheLiveList() {
        AirtelMoneyProvider p = new AirtelMoneyProvider();
        FlowContext ctx = new FlowContext("0961234567", new BigDecimal("100"), MobileNetwork.MTN);
        ctx.phase = FlowContext.Phase.NETWORK_PICK;

        UssdAction first = p.decide(ctx, UssdScreenParser.parse("Other Networks\n1. Mobile Account\n2. Cash", true, false));
        assertEquals(UssdAction.Type.SEND_TEXT, first.type);
        assertEquals("1", first.value);
        assertEquals(FlowContext.Phase.NETWORK_PICK, ctx.phase);

        UssdAction second = p.decide(ctx, UssdScreenParser.parse("Select MNO\n1. Zamtel\n2. MTN\n3. ZedMobile", true, false));
        assertEquals("2", second.value);                    // MTN is option 2 on this screen
        assertEquals(FlowContext.Phase.RECIPIENT_ENTRY, ctx.phase);
    }

    @Test
    public void providerStopsWhenTheOperatorIsNotListed() {
        AirtelMoneyProvider p = new AirtelMoneyProvider();
        FlowContext ctx = new FlowContext("0951234567", new BigDecimal("100"), MobileNetwork.ZAMTEL);
        ctx.phase = FlowContext.Phase.NETWORK_PICK;
        ctx.mobileAccountPicked = true;
        UssdAction a = p.decide(ctx, UssdScreenParser.parse("Select MNO\n1. MTN\n2. ZedMobile", true, false));
        assertEquals(UssdAction.Type.FAIL, a.type);
    }
}
