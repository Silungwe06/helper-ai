package com.silungwe.helperai.ussd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.silungwe.helperai.ussd.core.UssdBrowseLogic;
import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdMenuParser;
import com.silungwe.helperai.ussd.core.UssdOption;
import com.silungwe.helperai.ussd.core.UssdSecurityManager;

import org.junit.Test;

/** Simulated menus only: proves the browse rules, not real operator behaviour. */
public class UssdBrowseLogicTest {

    @Test public void recognisesShowRequests() {
        assertNotNull(UssdBrowseLogic.parseTopic("show me the data packages"));
        assertNotNull(UssdBrowseLogic.parseTopic("what are the airtel data bundles"));
        assertNotNull(UssdBrowseLogic.parseTopic("list internet plans"));
        assertEquals("Ikali offers", UssdBrowseLogic.parseTopic("show me offers").name);
        assertEquals("Ikali offers", UssdBrowseLogic.parseTopic("show me ikali offers").name);
        assertEquals("minutes and voice", UssdBrowseLogic.parseTopic("what minutes bundles are there").name);
        assertEquals("Soche", UssdBrowseLogic.parseTopic("i want soche").name);
        assertTrue(UssdBrowseLogic.parseTopic("i want to buy a data bundle").buy);
    }

    @Test public void ignoresBuyBalanceAndUnrelated() {
        assertNull(UssdBrowseLogic.parseTopic("what is a bundle"));
        assertNull(UssdBrowseLogic.parseTopic("buy airtime"));
        assertNull(UssdBrowseLogic.parseTopic("call mom"));
        assertNull(UssdBrowseLogic.parseTopic("set a timer for 5 minutes"));
        assertNull(UssdBrowseLogic.parseTopic("turn on voice"));
        assertNull(UssdBrowseLogic.parseTopic("check my data balance"));
        assertNull(UssdBrowseLogic.parseTopic("show me the time"));
        assertNull(UssdBrowseLogic.parseTopic("send 50 kwacha to 0971234567"));
        assertNull(UssdBrowseLogic.parseTopic(null));
    }

    @Test public void detectsProductsAndPrices() {
        assertTrue(UssdBrowseLogic.looksLikeProduct("500MB daily"));
        assertTrue(UssdBrowseLogic.looksLikeProduct("K10 bundle"));
        assertTrue(UssdBrowseLogic.looksLikeProduct("Weekly 2 GB"));
        assertFalse(UssdBrowseLogic.looksLikeProduct("Data Bundles"));
        assertFalse(UssdBrowseLogic.looksLikeProduct("My Account"));
    }

    @Test public void followsTowardsTopicButNeverIntoTransactions() {
        UssdBrowseLogic.Topic t = UssdBrowseLogic.parseTopic("show me data bundles");
        UssdMenu m = UssdMenuParser.parse("Airtel\n1. Send Money\n2. Buy Data Bundles\n3. My Account\n4. Pay Bills");
        UssdOption o = UssdBrowseLogic.chooseFollow(m, t.keywords);
        assertNotNull(o);
        assertEquals(2, o.number);
    }

    @Test public void doesNotFollowProductOptions() {
        UssdBrowseLogic.Topic t = UssdBrowseLogic.parseTopic("show data packages");
        UssdMenu m = UssdMenuParser.parse("Data Bundles\n1. 500MB K10\n2. 1GB K20\n3. 5GB K80");
        assertNull(UssdBrowseLogic.chooseFollow(m, t.keywords));
        assertTrue(UssdBrowseLogic.hasProducts(m));
        assertTrue(UssdBrowseLogic.titleMatches(m, t.keywords));
    }

    @Test public void returnsNullWhenNothingMatches() {
        UssdBrowseLogic.Topic t = UssdBrowseLogic.parseTopic("show data packages");
        UssdMenu m = UssdMenuParser.parse("Mobile Money\n1. Send Money\n2. Withdraw\n3. My Account");
        assertNull(UssdBrowseLogic.chooseFollow(m, t.keywords));
    }

    @Test public void blockedLabels() {
        assertTrue(UssdSecurityManager.isBrowseBlocked("Send Money"));
        assertTrue(UssdSecurityManager.isBrowseBlocked("Change PIN"));
        assertFalse(UssdSecurityManager.isBrowseBlocked("Buy Data Bundles"));
    }

    @Test public void formatCapsLongListsAndStatesReadOnly() {
        UssdMenu m = UssdMenuParser.parse("Bundles\n1. A 1GB\n2. B 2GB\n3. C 3GB\n4. D 4GB");
        String text = UssdBrowseLogic.format("Airtel", "Data Bundles", m, 2);
        assertTrue(text.contains("1. A 1GB"));
        assertFalse(text.contains("3. C 3GB"));
        assertTrue(text.contains("2 more"));
        assertTrue(text.contains("haven't selected or bought"));
    }
}
