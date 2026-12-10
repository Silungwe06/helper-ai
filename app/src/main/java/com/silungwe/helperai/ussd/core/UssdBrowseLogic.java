package com.silungwe.helperai.ussd.core;

import java.util.regex.Pattern;

/**
 * Rules for "show me the data packages" style requests: follow menu options that lead towards the
 * topic and STOP before anything that looks like a product, price or transaction. Browsing only reads.
 */
public final class UssdBrowseLogic {

    public static final class Topic {
        public final String name;
        public final String[] keywords;
        /** The user said buy/get/want: the app still only reads the menu; the user chooses and pays themselves. */
        public final boolean buy;

        Topic(String name, boolean buy, String... keywords) {
            this.name = name;
            this.buy = buy;
            this.keywords = keywords;
        }
    }

    /** Anything about bundles, packages, minutes, voice, offers, Ikali or Soche lives behind the bundle menu (*117# on Airtel). */
    private static final Pattern STRONG = Pattern.compile(
            "\\b(bundles?|packages?|packs?|ikali|soche|offers?|promos?|promotions?|internet|data plans?)\\b");
    private static final Pattern WEAK = Pattern.compile("\\b(minutes?|mins|voice|data)\\b");
    private static final Pattern COMPANION = Pattern.compile(
            "\\b(airtel|mtn|zamtel|available|show|list|buy|get|want|need|offers?|onnet|allnet|calls?|talk)\\b");
    private static final Pattern NOT_ABOUT_BUNDLES = Pattern.compile("\\b(timer|alarm|remind|reminder|countdown|volume|settings?)\\b");
    private static final Pattern NOT_BROWSE = Pattern.compile(
            "\\b(balance|usage|used|left|remaining|send|transfer|withdraw|pay|loan|borrow|airtime|top ?up|recharge|pin)\\b");
    private static final Pattern BUY = Pattern.compile("\\b(buy|purchase|subscribe|activate|get|want|need|take)\\b");
    private static final Pattern EXPLAIN = Pattern.compile("^(what is|what are|what s|explain|how does|how do|why|who)\\b");
    private static final Pattern CONCRETE = Pattern.compile("\\b(available|airtel|mtn|zamtel|my|show|list|ikali|soche|offers?)\\b");

    private static final Pattern PRODUCT = Pattern.compile(
            "(\\d+\\s*(mb|gb|kb|k|kwacha|zmw|days?|hrs?|hours?|mins?|minutes?|weeks?|months?))|(^\\s*k\\s?\\d)|(zmw\\s?\\d)",
            Pattern.CASE_INSENSITIVE);

    private UssdBrowseLogic() { }

    /** q must be lower-case, punctuation-free. Null when it is not about bundles/packages/minutes/offers or is a balance/transfer request. */
    public static Topic parseTopic(String q) {
        if (q == null || NOT_BROWSE.matcher(q).find() || NOT_ABOUT_BUNDLES.matcher(q).find()) return null;
        boolean strong = STRONG.matcher(q).find();
        if (!strong && !(WEAK.matcher(q).find() && COMPANION.matcher(q).find())) return null;
        if (EXPLAIN.matcher(q).find() && !CONCRETE.matcher(q).find()) return null;
        boolean buy = BUY.matcher(q).find();
        if (q.contains("soche")) return new Topic("Soche", buy, "soche");
        if (q.contains("ikali") || q.contains("offer") || q.contains("promo") || q.contains("deal")) {
            return new Topic("Ikali offers", buy, "ikali", "offer", "promo", "voice", "data");
        }
        if (q.contains("minute") || q.contains("mins") || q.contains("voice") || q.contains("call")) {
            return new Topic("minutes and voice", buy, "ikali", "voice", "minute", "call");
        }
        return new Topic(q.contains("data") || q.contains("internet") ? "data packages" : "packages", buy,
                "data", "pack", "bundle", "internet", "package", "plan");
    }

    /** Balance, send, pay, loan, PIN and timer style requests are never USSD browsing/matching requests. */
    public static boolean isExcluded(String q) {
        return q == null || NOT_BROWSE.matcher(q).find() || NOT_ABOUT_BUNDLES.matcher(q).find();
    }

    public static boolean looksLikeProduct(String label) {
        return label != null && PRODUCT.matcher(label).find();
    }

    public static boolean hasProducts(UssdMenu m) {
        for (UssdOption o : m.options) if (!o.navigation && looksLikeProduct(o.label)) return true;
        return false;
    }

    private static int hits(String text, String[] keywords) {
        String t = UssdChangeDetector.normalize(text);
        int n = 0;
        for (String k : keywords) if (t.contains(k)) n++;
        return n;
    }

    public static boolean titleMatches(UssdMenu m, String[] keywords) {
        return hits(m.title, keywords) > 0;
    }

    /** The option to open next, or null. Never a product, a navigation entry or a blocked/transactional label. */
    public static UssdOption chooseFollow(UssdMenu m, String[] keywords) {
        UssdOption best = null;
        int bestHits = 0;
        for (UssdOption o : m.options) {
            if (o.navigation || looksLikeProduct(o.label) || UssdSecurityManager.isBrowseBlocked(o.label)) continue;
            int h = hits(o.label, keywords);
            if (h > bestHits) {
                bestHits = h;
                best = o;
            }
        }
        return best;
    }

    public static String format(String serviceName, String pathLabels, UssdMenu menu, int maxOptions) {
        StringBuilder sb = new StringBuilder();
        sb.append(serviceName);
        if (pathLabels != null && !pathLabels.isEmpty()) sb.append(" > ").append(pathLabels);
        sb.append(":\n");
        int shown = 0;
        int total = 0;
        for (UssdOption o : menu.options) {
            if (o.navigation) continue;
            total++;
            if (shown < maxOptions) {
                sb.append(o.number).append(". ").append(o.label).append('\n');
                shown++;
            }
        }
        if (total == 0) sb.append(menu.raw).append('\n');
        if (total > shown) sb.append("...and ").append(total - shown).append(" more (see USSD Intelligence).\n");
        sb.append("I only read this. I haven't selected or bought anything.");
        return sb.toString();
    }
}
