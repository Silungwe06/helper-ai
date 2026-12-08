package com.silungwe.helperai.ussd.core;

import java.util.Locale;

/** Small pure-Java helpers for judging USSD replies and wording messages about them. */
public final class UssdReplyClassifier {
    private UssdReplyClassifier() { }

    /** "USSD code running...", "Please wait": the system's progress text, not the network's answer. */
    public static boolean isPlaceholder(String text) {
        if (text == null) return true;
        String t = text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) return true;
        if (t.length() > 60) return false;
        return t.contains("ussd code running") || t.contains("running...") || t.contains("running…")
                || t.contains("please wait") || t.contains("sending request") || t.equals("loading")
                || t.equals("loading...");
    }

    /** True when the reply is an error or empty, i.e. the app-to-network route is worth retrying via the dialer. */
    public static boolean needsFallback(UssdMenu menu) {
        return menu.kind == UssdMenu.Kind.ERROR || menu.kind == UssdMenu.Kind.EMPTY;
    }

    /**
     * What the network said, for error/empty replies only (system messages like "Connection problem or invalid
     * MMI code"). Never for PIN, input, confirmation or info screens: those can hold names, amounts or balances.
     */
    public static String safeExcerpt(UssdMenu menu, int max) {
        if (menu.kind != UssdMenu.Kind.ERROR) return "";
        String one = menu.raw.replaceAll("\\s+", " ").trim();
        if (one.isEmpty()) return "";
        return one.length() > max ? one.substring(0, max) + "..." : one;
    }

    /** Removes trailing full stops so sentences can be joined without ".." . */
    public static String tidy(String s) {
        if (s == null) return "";
        String t = s.trim();
        while (t.endsWith(".")) t = t.substring(0, t.length() - 1).trim();
        return t;
    }

    /** "a menu", "an error screen": for status lines. */
    public static String describe(UssdMenu.Kind kind) {
        switch (kind) {
            case MENU: return "a menu";
            case ERROR: return "an error screen";
            case INFO: return "an info screen";
            case INPUT_PROMPT: return "a screen asking for input";
            case PIN_PROMPT: return "a PIN screen";
            case CONFIRMATION: return "a confirmation screen";
            case EMPTY: return "an empty screen";
            default: return "a screen";
        }
    }

    /** True for failures of the transport itself (as opposed to a menu that simply didn't have the topic). */
    public static boolean isTransportFailure(String reason) {
        if (reason == null) return false;
        String r = reason.toLowerCase(Locale.ROOT);
        return r.contains("rejected the request") || r.contains("timeout") || r.contains("service unavailable")
                || r.contains("no answer") || r.contains("dialer") || r.contains("error screen")
                || r.contains("couldn't use the selected sim");
    }
}
