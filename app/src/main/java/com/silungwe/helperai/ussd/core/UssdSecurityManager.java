package com.silungwe.helperai.ussd.core;

import java.util.regex.Pattern;

/**
 * Safety rules for USSD automation. Conservative by design: anything that could move money, buy
 * something, subscribe, or ask for a PIN is NEVER explored or submitted automatically.
 * This build never types into USSD screens, never reads PINs and never sends USSD text to an AI.
 */
public final class UssdSecurityManager {

    private static final Pattern SENSITIVE_LABEL = Pattern.compile(
            "\\b(send|transfer|pay|payment|payments|withdraw|withdrawal|cash ?out|cash ?in|buy|purchase|airtime|"
                    + "top ?up|recharge|bundle|bundles|loan|loans|borrow|deposit|subscribe|subscription|"
                    + "confirm|remit|remittance|bill|bills|merchant|save|savings|invest|insurance|pin|password|"
                    + "reverse|reversal|change|reset|register|activate|unsubscribe|cancel service|financial|finance|credit|"
                    + "bank|banking|cash|wallet|float|agent)\\b");

    /** Labels browsing may never follow, even just to read what is behind them. */
    private static final Pattern BROWSE_BLOCKED = Pattern.compile(
            "\\b(send|transfer|withdraw|withdrawal|cash|pay|payment|payments|loan|loans|borrow|pin|password|confirm|"
                    + "reverse|reversal|merchant|register|unsubscribe|activate|deactivate|bill|bills|deposit|wallet|"
                    + "change|reset|float|agent)\\b");

    private static final Pattern PIN_WORDS = Pattern.compile("\\b(pin|password|passcode|secret code)\\b");

    private static final Pattern NAV_LABEL = Pattern.compile(
            "^(back|go back|previous|home|main menu|menu|exit|quit|next|more|next page|prev|cancel|end)$");

    private UssdSecurityManager() { }

    public static boolean isSensitiveLabel(String label) {
        return label != null && SENSITIVE_LABEL.matcher(label.toLowerCase(java.util.Locale.ROOT)).find();
    }

    public static boolean isBrowseBlocked(String label) {
        return label != null && BROWSE_BLOCKED.matcher(label.toLowerCase(java.util.Locale.ROOT)).find();
    }

    public static boolean isNavigationLabel(String label) {
        return label != null && NAV_LABEL.matcher(UssdChangeDetector.normalize(label)).matches();
    }

    public static boolean mentionsPin(String text) {
        return text != null && PIN_WORDS.matcher(text.toLowerCase(java.util.Locale.ROOT)).find();
    }

    /** Options that change state or commit something. They are recorded but never opened by learning. */
    private static final Pattern COMMIT_LABEL = Pattern.compile(
            "\\b(confirm|accept|reverse|reversal|unsubscribe|deactivate|delete|reset|register|activate|subscribe|"
                    + "loan|loans|borrow|invest|insurance|pin|password|change|cancel service)\\b");

    public static boolean isCommitLabel(String label) {
        return label != null && COMMIT_LABEL.matcher(label.toLowerCase(java.util.Locale.ROOT)).find();
    }

    /**
     * Learning opens menus (including Send / Withdraw / Airtime) only to READ their options; it stops at the first
     * prompt, PIN or confirmation and types nothing but menu numbers. Commit-style options are never opened.
     */
    public static boolean canExplore(UssdOption o) {
        return o != null && !o.navigation && !isCommitLabel(o.label);
    }

    /** After these screens automation must stop and hand over to the user. */
    public static boolean mustStopAutomation(UssdMenu m) {
        if (m == null) return true;
        switch (m.kind) {
            case PIN_PROMPT:
            case CONFIRMATION:
            case INPUT_PROMPT:
            case ERROR:
            case EMPTY:
            case MANUAL:
                return true;
            default:
                return false;
        }
    }
}
