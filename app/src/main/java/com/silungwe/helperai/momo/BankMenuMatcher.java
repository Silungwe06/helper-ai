package com.silungwe.helperai.momo;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Picks the requested bank out of a LIVE Airtel bank-selection screen. Option numbers are never
 * assumed: whatever number the screen shows next to the bank is the one to press. If the bank is
 * not listed (or two options match), nothing is returned and the caller must stop and tell the user.
 */
public final class BankMenuMatcher {
    private BankMenuMatcher() {}

    private static final Pattern NEXT = Pattern.compile("(?im)^\\s*n\\s*[.=:)\\-]\\s*next");

    public static UssdScreen.Option findOption(UssdScreen screen, BankDirectory.Bank bank, BankDirectory dir) {
        UssdScreen.Option hit = null;
        for (UssdScreen.Option o : screen.options) {
            if (dir.labelMatches(bank, o.label)) {
                if (hit != null) return null; // ambiguous: do not guess
                hit = o;
            }
        }
        return hit;
    }

    /** True when the screen offers a next page ("n = Next"), so the bank may be on a later page. */
    public static boolean hasNextPage(UssdScreen screen) {
        return NEXT.matcher(screen.text).find();
    }

    /** Labels shown on the screen, for reading back to the user or learning new aliases. */
    public static List<String> listedLabels(UssdScreen screen) {
        List<String> out = new ArrayList<String>();
        for (UssdScreen.Option o : screen.options) out.add(o.label);
        return out;
    }
}
