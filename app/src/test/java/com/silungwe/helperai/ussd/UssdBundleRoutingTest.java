package com.silungwe.helperai.ussd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import com.silungwe.helperai.ussd.core.UssdBrowseLogic;
import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdMenuParser;
import com.silungwe.helperai.ussd.core.UssdOption;

import org.junit.Test;

/** The real *117# root menu from the phone: each topic must pick the matching entry. */
public class UssdBundleRoutingTest {

    private static final String ROOT = "1. Ikali - Data and Voice\n2. Airtel SoChe Pack\n3. All networks Soche\n"
            + "4. Data Packs\n5. Buy for Other\n6. Balance Check\n7. Siliza-Airtime Loan\n8. Get Airtel App(1GB Free)\nn Next";

    private int pick(String q) {
        UssdBrowseLogic.Topic t = UssdBrowseLogic.parseTopic(q);
        assertNotNull(t);
        UssdMenu m = UssdMenuParser.parse(ROOT);
        UssdOption o = UssdBrowseLogic.chooseFollow(m, t.keywords);
        return o == null ? -1 : o.number;
    }

    @Test public void ikaliOffers() { assertEquals(1, pick("show me ikali offers")); }
    @Test public void minutes() { assertEquals(1, pick("show me the minutes bundles on airtel")); }
    @Test public void dataPackages() { assertEquals(4, pick("show me the data packages")); }
    @Test public void soche() { assertEquals(2, pick("show me soche")); }
}
