package com.silungwe.helperai.ussd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdMenuParser;
import com.silungwe.helperai.ussd.core.UssdSessionTracker;
import com.silungwe.helperai.ussd.core.UssdSessionTracker.Decision;

import org.junit.Test;

/** Simulated dialog screens: proves placement logic, not real operator behaviour. */
public class UssdSessionTrackerTest {

    private static final String PKG = "com.android.phone";
    private static final String ROOT = "Airtel Money\n1. Send Money\n2. Withdraw Cash\n3. My Account";
    private static final String WITHDRAW = "Withdraw Cash\n1. From Agent\n2. From ATM";

    private final UssdSessionTracker.Index none = menu -> null;

    private Decision see(UssdSessionTracker t, String text, long now) {
        return t.onScreen(UssdMenuParser.parse(text), text, PKG, now, none);
    }

    @Test public void unknownFirstMenuBecomesNewRoot() {
        UssdSessionTracker t = new UssdSessionTracker();
        assertEquals(Decision.Kind.NEW_ROOT, see(t, ROOT, 1000).kind);
    }

    @Test public void typedChoicePlacesNextMenuUnderIt() {
        UssdSessionTracker t = new UssdSessionTracker();
        UssdMenu root = UssdMenuParser.parse(ROOT);
        assertEquals(Decision.Kind.NEW_ROOT, see(t, ROOT, 1000).kind);
        t.confirmRoot(7, root);
        t.onChoice(2, PKG, 5000);
        Decision d = see(t, WITHDRAW, 8000);
        assertEquals(Decision.Kind.CHILD, d.kind);
        assertEquals(7, d.serviceId);
        assertEquals("2", d.path);
    }

    @Test public void titleEchoPlacesMenuWithoutAChoice() {
        UssdSessionTracker t = new UssdSessionTracker();
        see(t, ROOT, 1000);
        t.confirmRoot(7, UssdMenuParser.parse(ROOT));
        Decision d = see(t, WITHDRAW, 8000);
        assertEquals(Decision.Kind.CHILD, d.kind);
        assertEquals("2", d.path);
    }

    @Test public void knownMenuIsRecognisedWherever() {
        UssdSessionTracker t = new UssdSessionTracker();
        UssdSessionTracker.Index idx = menu -> new UssdSessionTracker.Located(3, "2/1");
        Decision d = t.onScreen(UssdMenuParser.parse(WITHDRAW), WITHDRAW, PKG, 1000, idx);
        assertEquals(Decision.Kind.KNOWN, d.kind);
        assertEquals("2/1", d.path);
    }

    @Test public void promptAfterChoiceIsStoredButLaterDigitsAreNotChoices() {
        UssdSessionTracker t = new UssdSessionTracker();
        see(t, ROOT, 1000);
        t.confirmRoot(7, UssdMenuParser.parse(ROOT));
        t.onChoice(1, PKG, 2000);
        Decision d = see(t, "Enter mobile number:", 3000);
        assertEquals(Decision.Kind.CHILD, d.kind);
        assertEquals("1", d.path);
        t.onChoice(1, PKG, 4000); // e.g. digits of a phone number: not a menu choice any more
        assertEquals(Decision.Kind.IGNORE, see(t, "Enter amount:", 5000).kind);
        assertEquals(Decision.Kind.IGNORE, see(t, "Send K50 to John?\n1. Yes\n2. No", 6000).kind);
    }

    @Test public void choiceMustBeARealOptionAndSessionMustBeFresh() {
        UssdSessionTracker t = new UssdSessionTracker();
        see(t, ROOT, 1000);
        t.confirmRoot(7, UssdMenuParser.parse(ROOT));
        t.onChoice(9, PKG, 2000);                         // not an option
        t.onChoice(1, PKG, 200_000);                      // session long over
        assertEquals(Decision.Kind.NEW_ROOT, see(t, "Other\n1. A thing\n2. B thing", 300_000).kind);
    }

    @Test public void duplicateEventsAreIgnored() {
        UssdSessionTracker t = new UssdSessionTracker();
        see(t, ROOT, 1000);
        assertEquals(Decision.Kind.IGNORE, see(t, ROOT, 1500).kind);
    }

    @Test public void sanitiseKeepsPersonalDataOut() {
        UssdMenu confirm = UssdMenuParser.parse("Send K50 to John Banda 0971234567?\n1. Yes\n2. No");
        UssdMenu s = UssdSessionTracker.sanitize(confirm);
        assertEquals("", s.raw);
        assertTrue(s.options.isEmpty());
        assertEquals("(confirmation screen)", s.title);
        UssdMenu result = UssdSessionTracker.sanitize(UssdMenuParser.parse("Your balance is K125.50"));
        assertEquals("(result screen)", result.title);
        assertEquals("PIN prompt", UssdSessionTracker.sanitize(UssdMenuParser.parse("Enter your PIN")).title);
    }
}
