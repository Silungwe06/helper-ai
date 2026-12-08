package com.silungwe.helperai.ussd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdMenuParser;
import com.silungwe.helperai.ussd.core.UssdReplyClassifier;

import org.junit.Test;

public class UssdReplyClassifierTest {

    @Test
    public void progressTextIsNotAnAnswer() {
        assertTrue(UssdReplyClassifier.isPlaceholder("USSD code running..."));
        assertTrue(UssdReplyClassifier.isPlaceholder("  Please wait  "));
        assertTrue(UssdReplyClassifier.isPlaceholder(""));
        assertFalse(UssdReplyClassifier.isPlaceholder("1. Send Money\n2. Get Cash\n3. Make Payment"));
        assertFalse(UssdReplyClassifier.isPlaceholder("Connection problem or invalid MMI code."));
    }

    @Test
    public void errorAndEmptyRepliesTriggerTheDialerFallback() {
        assertTrue(UssdReplyClassifier.needsFallback(UssdMenuParser.parse("Connection problem or invalid MMI code.")));
        assertTrue(UssdReplyClassifier.needsFallback(UssdMenuParser.parse("")));
        assertFalse(UssdReplyClassifier.needsFallback(UssdMenuParser.parse("1. Send Money\n2. Get Cash")));
        assertFalse(UssdReplyClassifier.needsFallback(UssdMenuParser.parse("Welcome to Airtel Money")));
    }

    @Test
    public void onlyErrorRepliesAreQuotedBack() {
        UssdMenu err = UssdMenuParser.parse("Connection problem or invalid MMI code.");
        assertEquals("Connection problem or invalid MMI code.", UssdReplyClassifier.safeExcerpt(err, 140));
        assertTrue(UssdReplyClassifier.safeExcerpt(err, 10).endsWith("..."));
        // Balances, recipients and PIN screens are never echoed into messages or logs.
        assertEquals("", UssdReplyClassifier.safeExcerpt(UssdMenuParser.parse("Your balance is K1500.00"), 140));
        assertEquals("", UssdReplyClassifier.safeExcerpt(UssdMenuParser.parse("Enter PIN to send K50 to SHARON"), 140));
        assertEquals("", UssdReplyClassifier.safeExcerpt(UssdMenuParser.parse("Enter amount"), 140));
    }

    @Test
    public void tidyRemovesDoubleFullStops() {
        assertEquals("The network rejected the request (code -1)",
                UssdReplyClassifier.tidy("The network rejected the request (code -1)."));
        assertEquals("a", UssdReplyClassifier.tidy("a.. "));
    }

    @Test
    public void statusWordingIsGrammatical() {
        assertEquals("an error screen", UssdReplyClassifier.describe(UssdMenu.Kind.ERROR));
        assertEquals("a menu", UssdReplyClassifier.describe(UssdMenu.Kind.MENU));
        assertEquals("a PIN screen", UssdReplyClassifier.describe(UssdMenu.Kind.PIN_PROMPT));
    }

    @Test
    public void transportFailuresAreRecognised() {
        assertTrue(UssdReplyClassifier.isTransportFailure("Airtel Money: The network rejected the request (code -1)."));
        assertTrue(UssdReplyClassifier.isTransportFailure("No answer from the network (timeout)."));
        assertFalse(UssdReplyClassifier.isTransportFailure("Airtel Money has no entry about data packages"));
    }
}
