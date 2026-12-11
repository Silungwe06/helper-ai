package com.silungwe.helperai.ussd.core;

/**
 * Works out WHERE in a service's menu tree a screen belongs while the user dials by hand (or while
 * another feature drives the dialog), so every menu seen can be stored under the right path.
 * Pure Java: the database lookup is injected. Never sees PINs: the only input it accepts is a 1-2 digit
 * menu choice, and only while the previous screen was a numbered menu that really has that option.
 */
public final class UssdSessionTracker {

    public interface Index {
        /** Stored node that this live menu IS (same options), or null. */
        Located locate(UssdMenu live);
    }

    public static final class Located {
        public final long serviceId;
        public final String path;

        public Located(long serviceId, String path) {
            this.serviceId = serviceId;
            this.path = path;
        }
    }

    public static final class Decision {
        public enum Kind { KNOWN, CHILD, NEW_ROOT, IGNORE }

        public final Kind kind;
        public final long serviceId;
        public final String path;

        Decision(Kind kind, long serviceId, String path) {
            this.kind = kind;
            this.serviceId = serviceId;
            this.path = path;
        }
    }

    private static final long SESSION_GAP_MS = 90_000;
    private static final long DUP_MS = 2_500;

    private long curService = -1;
    private String curPath = "";
    private UssdMenu curMenu;
    private long lastAt;
    private String lastPkg;
    private String lastText = "";
    private int choice = -1;

    public synchronized void reset() {
        curService = -1;
        curPath = "";
        curMenu = null;
        choice = -1;
        lastText = "";
    }

    /** A 1-2 digit entry seen in the USSD input box. Accepted only for a real option of the menu on screen. */
    public synchronized void onChoice(int n, String pkg, long now) {
        if (curMenu == null || curMenu.kind != UssdMenu.Kind.MENU || now - lastAt > SESSION_GAP_MS) return;
        if (lastPkg != null && pkg != null && !lastPkg.equals(pkg)) return;
        if (curMenu.optionByNumber(n) != null) choice = n;
    }

    /** After the caller created a service for a NEW_ROOT decision. */
    public synchronized void confirmRoot(long serviceId, UssdMenu menu) {
        curService = serviceId;
        curPath = "";
        curMenu = menu.kind == UssdMenu.Kind.MENU ? menu : null;
        choice = -1;
    }

    public synchronized Decision onScreen(UssdMenu m, String text, String pkg, long now, Index idx) {
        if (m == null || m.kind == UssdMenu.Kind.EMPTY) return ignore();
        if (text.equals(lastText) && now - lastAt < DUP_MS) return ignore();
        boolean expired = curService < 0 || now - lastAt > SESSION_GAP_MS;
        lastText = text;
        lastAt = now;
        lastPkg = pkg;

        if (m.kind == UssdMenu.Kind.MENU && m.isReliablyReadable()) {
            Located loc = idx.locate(m);
            if (loc != null) return moveTo(loc.serviceId, loc.path, m, Decision.Kind.KNOWN);
            if (!expired && curMenu != null) {
                int n = pick(m);
                if (n > 0) return moveTo(curService, UssdNodeSnapshot.childPath(curPath, n), m, Decision.Kind.CHILD);
            }
            return new Decision(Decision.Kind.NEW_ROOT, -1, "");
        }
        // Prompts, confirmations and results: only placed when the user's menu choice is certain.
        // Either way this ends the menu context: later digits (numbers, amounts) are NOT menu choices.
        boolean placed = !expired && curMenu != null && choice > 0;
        int n = placed ? pick(m) : -1;
        String parentPath = curPath;
        long service = curService;
        curMenu = null;
        choice = -1;
        if (placed) return new Decision(Decision.Kind.CHILD, service, UssdNodeSnapshot.childPath(parentPath, n));
        return ignore();
    }

    private int pick(UssdMenu next) {
        int n = choice;
        choice = -1;
        if (n > 0) return n;
        return inferFromTitle(curMenu, next);
    }

    private Decision moveTo(long service, String path, UssdMenu m, Decision.Kind kind) {
        curService = service;
        curPath = path;
        curMenu = m;
        choice = -1;
        return new Decision(kind, service, path);
    }

    private static Decision ignore() {
        return new Decision(Decision.Kind.IGNORE, -1, "");
    }

    /** If the new screen's title echoes exactly one option of the previous menu, that was the choice. */
    static int inferFromTitle(UssdMenu prev, UssdMenu next) {
        if (prev == null) return -1;
        String title = UssdChangeDetector.normalize(next.title);
        if (title.length() < 3) return -1;
        int found = -1;
        for (UssdOption o : prev.options) {
            if (o.navigation) continue;
            String label = UssdChangeDetector.normalize(o.label);
            if (label.length() < 3) continue;
            if (title.contains(label) || label.contains(title)) {
                if (found > 0) return -1; // ambiguous
                found = o.number;
            }
        }
        return found;
    }

    /** What may be stored: menus in full, input prompts as text, everything else only as its type. */
    public static UssdMenu sanitize(UssdMenu m) {
        switch (m.kind) {
            case MENU:
                return m;
            case INPUT_PROMPT:
                return new UssdMenu(m.title, new java.util.ArrayList<UssdOption>(), m.kind, "");
            case PIN_PROMPT:
                return new UssdMenu("PIN prompt", new java.util.ArrayList<UssdOption>(), m.kind, "");
            case CONFIRMATION:
                return new UssdMenu("(confirmation screen)", new java.util.ArrayList<UssdOption>(), m.kind, "");
            default:
                return new UssdMenu("(result screen)", new java.util.ArrayList<UssdOption>(), m.kind, "");
        }
    }
}
