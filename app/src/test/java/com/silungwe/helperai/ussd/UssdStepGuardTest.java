package com.silungwe.helperai.ussd;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdMenuParser;
import com.silungwe.helperai.ussd.core.UssdStepGuard;

import org.junit.Test;

public class UssdStepGuardTest {
    private static final String ROOT = "1. Ikali - Data and Voice\n2. Airtel SoChe Pack\n3. All networks Soche\n"
            + "4. Data Packs\n5. Buy for Other\n6. Balance Check\n7. Siliza-Airtime Loan\n8. Get Airtel App(1GB Free)\nn Next";

    @Test public void allowsPlainMenus() {
        UssdMenu m = UssdMenuParser.parse(ROOT);
        assertNull(UssdStepGuard.problem(m, 1));
        assertNull(UssdStepGuard.problem(m, 3));
        assertNull(UssdStepGuard.problem(m, 4));
    }

    @Test public void refusesLoansAndMissing() {
        UssdMenu m = UssdMenuParser.parse(ROOT);
        assertNotNull(UssdStepGuard.problem(m, 7));
        assertNotNull(UssdStepGuard.problem(m, 9));
    }

    @Test public void refusesProductsAndPrompts() {
        UssdMenu p = UssdMenuParser.parse("Select:\n1. K2=7Mins Onnet, 26Hrs\n2. K5=32Mins Onnet, 24Hrs\n3. K10=42Mins Allnet, 7Days");
        assertNotNull(UssdStepGuard.problem(p, 1));
        UssdMenu pin = UssdMenuParser.parse("Enter your PIN to confirm");
        assertNotNull(UssdStepGuard.problem(pin, 1));
    }
}
