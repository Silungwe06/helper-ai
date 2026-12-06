package com.silungwe.helperai.momo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One USSD response as read from the system dialog. Only visible, non-editable text is ever put
 * here: the contents of the input field are never read, so a PIN can never end up in this object.
 */
public final class UssdScreen {
    public enum Kind { MENU, CONFIRM, PROMPT_NUMBER, PROMPT_AMOUNT, PIN_PROMPT, ERROR, INFO, UNKNOWN }

    public static final class Option {
        public final int number;
        public final String label;

        public Option(int number, String label) {
            this.number = number;
            this.label = label;
        }
    }

    public final String text;
    public final List<Option> options;
    public final boolean hasInput;
    public final boolean passwordInput;
    public final Kind kind;

    UssdScreen(String text, List<Option> options, boolean hasInput, boolean passwordInput, Kind kind) {
        this.text = text;
        this.options = Collections.unmodifiableList(new ArrayList<Option>(options));
        this.hasInput = hasInput;
        this.passwordInput = passwordInput;
        this.kind = kind;
    }

    /** First option whose label contains every keyword (case-insensitive), or null. */
    public Option find(String... keywords) {
        for (Option o : options) {
            String l = o.label.toLowerCase(java.util.Locale.ROOT);
            boolean all = true;
            for (String k : keywords) {
                if (!l.contains(k)) { all = false; break; }
            }
            if (all) return o;
        }
        return null;
    }
}
