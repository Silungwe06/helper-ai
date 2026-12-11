package com.silungwe.helperai.ussd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.silungwe.helperai.ussd.core.UssdChangeDetector;
import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdMenuParser;
import com.silungwe.helperai.ussd.core.UssdNavigationPlanner;
import com.silungwe.helperai.ussd.core.UssdNodeSnapshot;
import com.silungwe.helperai.ussd.core.UssdOption;
import com.silungwe.helperai.ussd.core.UssdSecurityManager;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Simulated USSD responses only. These prove the parsing and safety LOGIC; they say nothing
 * about real Airtel behaviour, which must be checked on a physical SIM.
 */
public class UssdCoreTest {

    private static final String MAIN = "Mobile Money\n1. Send Money\n2. Withdraw Money\n3. Buy Airtime\n"
            + "4. Make Payments\n5. Financial Services\n6. My Account\n0. Back";

    private static UssdNodeSnapshot node(String path, String title, UssdMenu m) {
        UssdNodeSnapshot n = new UssdNodeSnapshot(1, path, title, m.kind, 1, 0);
        n.options.addAll(m.options);
        return n;
    }

    // ---- parsing
    @Test public void parsesFlatMenu() {
        UssdMenu m = UssdMenuParser.parse(MAIN);
        assertEquals(UssdMenu.Kind.MENU, m.kind);
        assertEquals("Mobile Money", m.title);
        assertEquals(7, m.options.size());
        assertEquals("Send Money", m.options.get(0).label);
        assertEquals(6, m.options.get(5).number);
        assertTrue(m.isReliablyReadable());
    }

    @Test public void parsesLooseNumbering() {
        UssdMenu m = UssdMenuParser.parse("Choose\n1 Balance\n2 Statement\n3 Help");
        assertEquals(3, m.options.size());
        assertEquals(UssdMenu.Kind.MENU, m.kind);
    }

    @Test public void parsesNestedMenuAndMarksNavigation() {
        UssdMenu m = UssdMenuParser.parse("My Account\r\n1) Balance\r\n2) Mini Statement\r\n3) Language\r\n0) Back");
        assertEquals(4, m.options.size());
        assertTrue(m.options.get(3).navigation);
        assertFalse(m.options.get(2).navigation);
    }

    @Test public void classifiesPromptsAndErrors() {
        assertEquals(UssdMenu.Kind.PIN_PROMPT, UssdMenuParser.parse("Enter your PIN").kind);
        assertEquals(UssdMenu.Kind.INPUT_PROMPT, UssdMenuParser.parse("Enter mobile number:").kind);
        assertEquals(UssdMenu.Kind.ERROR, UssdMenuParser.parse("Invalid MMI code").kind);
        assertEquals(UssdMenu.Kind.CONFIRMATION, UssdMenuParser.parse("Send K50 to 0971234567?\n1. Yes\n2. No").kind);
        assertEquals(UssdMenu.Kind.EMPTY, UssdMenuParser.parse("   ").kind);
        assertEquals(UssdMenu.Kind.EMPTY, UssdMenuParser.parse(null).kind);
        assertEquals(UssdMenu.Kind.INFO, UssdMenuParser.parse("Thank you for using the service").kind);
    }

    @Test public void duplicateNumbersAreUnreliable() {
        UssdMenu m = UssdMenuParser.parse("Menu\n1. A\n1. B\n2. C");
        assertFalse(m.isReliablyReadable());
    }

    // ---- security
    @Test public void commitOptionsAreNeverExplorableButMoneyMenusAreReadable() {
        UssdMenu m = UssdMenuParser.parse(MAIN);
        for (UssdOption o : m.options) {
            assertEquals(o.label, !o.navigation, UssdSecurityManager.canExplore(o));
        }
        for (String label : new String[]{"Confirm", "Reverse Transaction", "Change PIN", "Borrow Loan", "Unsubscribe"}) {
            assertFalse(label, UssdSecurityManager.canExplore(new UssdOption(1, label, false, false)));
        }
    }

    @Test public void automationStopsOnPinConfirmInputError() {
        assertTrue(UssdSecurityManager.mustStopAutomation(UssdMenuParser.parse("Enter your PIN")));
        assertTrue(UssdSecurityManager.mustStopAutomation(UssdMenuParser.parse("Send K5?\n1. Yes\n2. No")));
        assertTrue(UssdSecurityManager.mustStopAutomation(UssdMenuParser.parse("Enter amount")));
        assertTrue(UssdSecurityManager.mustStopAutomation(null));
        assertFalse(UssdSecurityManager.mustStopAutomation(UssdMenuParser.parse(MAIN)));
    }

    @Test public void pinWordingDetected() {
        assertTrue(UssdSecurityManager.mentionsPin("Please enter your PIN to continue"));
        assertFalse(UssdSecurityManager.mentionsPin("Pinned items"));
    }

    // ---- change detection
    @Test public void detectsAddedRemovedRenumberedRenamed() {
        UssdMenu old = UssdMenuParser.parse("M\n1. Balance\n2. Statement\n3. Language\n4. Help");
        UssdMenu now = UssdMenuParser.parse("M\n1. Statement\n2. Balance\n3. Settings\n4. Help\n5. Offers");
        UssdChangeDetector.UssdChange c = UssdChangeDetector.diff(old.options, now.options);
        assertFalse(c.isEmpty());
        assertEquals(2, c.renumbered.size());
        assertEquals(1, c.relabelled.size()); // 3. Language => Settings
        assertEquals(1, c.added.size());
        assertEquals("Offers", c.added.get(0));
        assertTrue(c.removed.isEmpty());
    }

    @Test public void identicalMenusHaveNoChange() {
        UssdMenu a = UssdMenuParser.parse(MAIN);
        UssdMenu b = UssdMenuParser.parse(MAIN);
        assertTrue(UssdChangeDetector.diff(a.options, b.options).isEmpty());
        assertEquals(1.0, UssdChangeDetector.similarity(a.options, b.options), 0.0001);
    }

    @Test public void removedOptionDetected() {
        UssdMenu a = UssdMenuParser.parse("M\n1. One\n2. Two\n3. Three");
        UssdMenu b = UssdMenuParser.parse("M\n1. One\n2. Two");
        UssdChangeDetector.UssdChange c = UssdChangeDetector.diff(a.options, b.options);
        assertEquals(Arrays.asList("Three"), c.removed);
    }

    // ---- navigation
    @Test public void buildsAndValidatesCodes() {
        assertEquals("*115*6*1#", UssdNavigationPlanner.buildCode("*115#", Arrays.asList(6, 1)));
        assertEquals("*115#", UssdNavigationPlanner.buildCode("*115#", new ArrayList<Integer>()));
        assertNull(UssdNavigationPlanner.buildCode("*#06#", Arrays.asList(1)));
        assertNull(UssdNavigationPlanner.buildCode("**21*0977#", Arrays.asList(1)));
        assertNull(UssdNavigationPlanner.buildCode("115", Arrays.asList(1)));
        assertNull(UssdNavigationPlanner.buildCode("*115#", Arrays.asList(123)));
        assertFalse(UssdNavigationPlanner.isValidUssdCode("*115*1#;rm"));
    }

    @Test public void resolvesPathToNestedOption() {
        UssdMenu root = UssdMenuParser.parse(MAIN);
        UssdMenu acct = UssdMenuParser.parse("My Account\n1. Balance\n2. Mini Statement\n0. Back");
        List<UssdNodeSnapshot> nodes = Arrays.asList(node("", "Mobile Money", root), node("6", "My Account", acct));
        UssdNavigationPlanner.Plan p = UssdNavigationPlanner.findPlan("*115#", nodes, "balance");
        assertNotNull(p);
        assertEquals(Arrays.asList(6, 1), p.allNumbers());
        assertFalse(p.hasSensitiveStep());
        assertEquals("*115*6#", UssdNavigationPlanner.buildCode(p.entryCode, p.parentNumbers().isEmpty()
                ? new ArrayList<Integer>() : Arrays.asList(6)));
    }

    @Test public void sensitiveGoalIsFlaggedManual() {
        UssdMenu root = UssdMenuParser.parse(MAIN);
        List<UssdNodeSnapshot> nodes = Arrays.asList(node("", "Mobile Money", root));
        UssdNavigationPlanner.Plan p = UssdNavigationPlanner.findPlan("*115#", nodes, "send money");
        assertNotNull(p);
        assertTrue(p.hasSensitiveStep());
        assertFalse(p.parentPathHasSensitiveStep());
        assertEquals(Arrays.asList(1), p.allNumbers());
    }

    @Test public void unknownGoalReturnsNull() {
        UssdMenu root = UssdMenuParser.parse(MAIN);
        assertNull(UssdNavigationPlanner.findPlan("*115#", Arrays.asList(node("", "Mobile Money", root)), "holiday booking"));
    }

    @Test public void liveMenuVerificationBlocksBlindNavigation() {
        UssdMenu changed = UssdMenuParser.parse("Mobile Money\n1. Balance\n2. Send Money\n3. Help");
        assertEquals(UssdNavigationPlanner.Match.CHANGED, UssdNavigationPlanner.verifyLive(changed, 1, "Send Money"));
        assertEquals(UssdNavigationPlanner.Match.MATCH, UssdNavigationPlanner.verifyLive(changed, 2, "Send Money"));
        assertEquals(UssdNavigationPlanner.Match.UNREADABLE, UssdNavigationPlanner.verifyLive(UssdMenuParser.parse("Enter PIN"), 1, "x"));
        assertEquals(UssdNavigationPlanner.Match.UNREADABLE, UssdNavigationPlanner.verifyLive(null, 1, "x"));
    }

    @Test public void interruptedSessionYieldsUnreadable() {
        assertEquals(UssdNavigationPlanner.Match.UNREADABLE,
                UssdNavigationPlanner.verifyLive(UssdMenuParser.parse("USSD code running..."), 1, "x"));
    }
}
