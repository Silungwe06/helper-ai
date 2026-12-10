package com.silungwe.helperai.ussd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.silungwe.helperai.ussd.core.UssdFollowUp;
import com.silungwe.helperai.ussd.core.UssdFollowUp.Kind;
import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdMenuParser;
import com.silungwe.helperai.ussd.core.UssdOption;

import org.junit.Test;

public class UssdFollowUpTest {

    private static final String MENU = "Ikali - Data and Voice\n1. Ikali - Data and Voice\n2. Airtel SoChe Pack\n"
            + "3. All networks Soche\n4. Data Packs\n5. Buy for Other\n6. Balance Check\n7. Siliza-Airtime Loan";

    @Test
    public void numbersAndWords() {
        assertEquals(Kind.SELECT_NUMBER, UssdFollowUp.parse("1").kind);
        assertEquals(3, UssdFollowUp.parse("option 3").number);
        assertEquals(2, UssdFollowUp.parse("I choose 2").number);
        assertEquals(2, UssdFollowUp.parse("the second one").number);
        assertEquals(1, UssdFollowUp.parse("first").number);
    }

    @Test
    public void controlWords() {
        assertEquals(Kind.STOP, UssdFollowUp.parse("stop").kind);
        assertEquals(Kind.STOP, UssdFollowUp.parse("Cancel the USSD.").kind);
        assertEquals(Kind.BACK, UssdFollowUp.parse("go back").kind);
        assertEquals(Kind.REPEAT, UssdFollowUp.parse("Show me the ones available there first").kind);
        assertEquals(Kind.DIAL, UssdFollowUp.parse("open the dialer").kind);
    }

    @Test
    public void labelRequest() {
        UssdFollowUp.Result r = UssdFollowUp.parse("I want all network soche");
        assertEquals(Kind.SELECT_LABEL, r.kind);
        UssdMenu m = UssdMenuParser.parse(MENU);
        UssdOption o = UssdFollowUp.matchLabel(m, r.label);
        assertNotNull(o);
        assertEquals(3, o.number);
    }

    @Test
    public void labelMatchingIsStrict() {
        UssdMenu m = UssdMenuParser.parse(MENU);
        assertEquals(4, UssdFollowUp.matchLabel(m, "data packs").number);
        assertNull(UssdFollowUp.matchLabel(m, "weekly soche"));
        assertNull(UssdFollowUp.matchLabel(m, "bitcoin"));
    }

    @Test
    public void actionWithoutMenu() {
        assertTrue(UssdFollowUp.looksLikeUssdAction("I want all network soche"));
        assertTrue(!UssdFollowUp.looksLikeUssdAction("what is the capital of Zambia"));
    }
}
