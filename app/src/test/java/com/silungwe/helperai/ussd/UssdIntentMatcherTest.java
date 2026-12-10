package com.silungwe.helperai.ussd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.silungwe.helperai.ussd.core.UssdIntentMatcher;
import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdNodeSnapshot;
import com.silungwe.helperai.ussd.core.UssdOption;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class UssdIntentMatcherTest {

    private static UssdNodeSnapshot node(String path, String title, String... labels) {
        UssdNodeSnapshot n = new UssdNodeSnapshot(0, path, title, UssdMenu.Kind.MENU, 1, 0);
        for (int i = 0; i < labels.length; i++) n.options.add(new UssdOption(i + 1, labels[i], false, false));
        return n;
    }

    private static List<UssdNodeSnapshot> tree() {
        List<UssdNodeSnapshot> nodes = new ArrayList<>();
        nodes.add(node("", "Airtel", "Ikali - Data and Voice", "Data Packs", "Airtel SoChe Pack", "Buy for Other",
                "Balance Check", "Siliza-Airtime Loan"));
        nodes.add(node("1", "Ikali - Data and Voice", "Ikali Daily K2 - 150MB", "Ikali Weekly K10 - 1GB",
                "Ikali Monthly K50 - 5GB", "Ikali Special K20 - 300MB"));
        nodes.add(node("2", "Data Packs", "Daily 100MB K5", "Weekly 1GB K20"));
        return nodes;
    }

    @Test
    public void ikaliForK2FindsTheK2Option() {
        UssdIntentMatcher.Request r = UssdIntentMatcher.parse("I want to buy ikali for K2");
        assertEquals("2", r.price);
        assertTrue(r.worthMatching());
        List<UssdIntentMatcher.Candidate> c = UssdIntentMatcher.rank(r, tree(), 3);
        assertEquals("Ikali Daily K2 - 150MB", c.get(0).option.label);
        assertEquals(1, c.get(0).parentNumbers.size());
        assertEquals(1, (int) c.get(0).parentNumbers.get(0));
        assertTrue(UssdIntentMatcher.isConfident(r, c));
        assertEquals("Ikali - Data and Voice > Ikali Daily K2 - 150MB", c.get(0).trail());
    }

    @Test
    public void k2DoesNotMatchK20() {
        UssdIntentMatcher.Request r = UssdIntentMatcher.parse("ikali k2");
        List<UssdIntentMatcher.Candidate> c = UssdIntentMatcher.rank(r, tree(), 5);
        assertEquals("Ikali Daily K2 - 150MB", c.get(0).option.label);
    }

    @Test
    public void weeklyK10IsFound() {
        UssdIntentMatcher.Request r = UssdIntentMatcher.parse("give me ikali K10 weekly");
        List<UssdIntentMatcher.Candidate> c = UssdIntentMatcher.rank(r, tree(), 3);
        assertEquals("Ikali Weekly K10 - 1GB", c.get(0).option.label);
    }

    @Test
    public void dataPackWithPriceAndPeriodUsesTheRightMenu() {
        UssdIntentMatcher.Request r = UssdIntentMatcher.parse("buy a daily data pack for K5");
        List<UssdIntentMatcher.Candidate> c = UssdIntentMatcher.rank(r, tree(), 3);
        assertEquals("Daily 100MB K5", c.get(0).option.label);
        assertEquals(2, (int) c.get(0).parentNumbers.get(0));
    }

    @Test
    public void requestsWithoutSpecificsAreLeftToNormalBrowsing() {
        assertFalse(UssdIntentMatcher.parse("show me ikali").worthMatching());
        assertFalse(UssdIntentMatcher.parse("tell me a joke").worthMatching());
    }

    @Test
    public void loansAndTransfersAreNeverOffered() {
        UssdIntentMatcher.Request r = UssdIntentMatcher.parse("I want an airtime loan K2");
        for (UssdIntentMatcher.Candidate c : UssdIntentMatcher.rank(r, tree(), 10)) {
            assertFalse(c.option.label.toLowerCase().contains("loan"));
        }
    }

    @Test
    public void unknownPriceIsNotConfident() {
        UssdIntentMatcher.Request r = UssdIntentMatcher.parse("buy ikali for K7");
        List<UssdIntentMatcher.Candidate> c = UssdIntentMatcher.rank(r, tree(), 3);
        assertFalse(UssdIntentMatcher.isConfident(r, c));
    }
}
