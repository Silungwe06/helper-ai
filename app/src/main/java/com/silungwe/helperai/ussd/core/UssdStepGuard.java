package com.silungwe.helperai.ussd.core;

/** Decides whether the app may type a menu number on the user's behalf while walking a menu. Pure Java. */
public final class UssdStepGuard {

    private UssdStepGuard() { }

    /** Why the number may NOT be typed, or null when it is a plain, non-transaction menu entry. */
    public static String problem(UssdMenu menu, int number) {
        if (menu.kind != UssdMenu.Kind.MENU || !menu.isReliablyReadable()) {
            return "the screen wasn't a numbered menu I can safely read (" + UssdReplyClassifier.describe(menu.kind) + ")";
        }
        if (UssdSecurityManager.mustStopAutomation(menu)) return "the screen needs you (PIN or confirmation)";
        UssdOption o = menu.optionByNumber(number);
        if (o == null) return "option " + number + " is not on that menu any more";
        String l = o.label;
        if (UssdSecurityManager.isBrowseBlocked(l) || UssdSecurityManager.isSensitiveLabel(l) || UssdBrowseLogic.looksLikeProduct(l)) {
            return "\"" + l + "\" is a purchase or transaction option";
        }
        return null;
    }
}
