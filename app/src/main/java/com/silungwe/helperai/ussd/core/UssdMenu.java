package com.silungwe.helperai.ussd.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** A parsed USSD screen. */
public final class UssdMenu {
    public enum Kind { MENU, INPUT_PROMPT, PIN_PROMPT, CONFIRMATION, INFO, ERROR, EMPTY, MANUAL }

    public final String title;
    public final List<UssdOption> options;
    public final Kind kind;
    public final String raw;

    public UssdMenu(String title, List<UssdOption> options, Kind kind, String raw) {
        this.title = title == null ? "" : title;
        this.options = Collections.unmodifiableList(new ArrayList<>(options));
        this.kind = kind;
        this.raw = raw == null ? "" : raw;
    }

    /** True when the option list was read cleanly: at least 2 options and no repeated numbers. */
    public boolean isReliablyReadable() {
        if (kind != Kind.MENU || options.size() < 2) return false;
        java.util.HashSet<Integer> seen = new java.util.HashSet<>();
        for (UssdOption o : options) {
            if (!seen.add(o.number)) return false;
        }
        return true;
    }

    public UssdOption optionByNumber(int n) {
        for (UssdOption o : options) if (o.number == n) return o;
        return null;
    }
}
