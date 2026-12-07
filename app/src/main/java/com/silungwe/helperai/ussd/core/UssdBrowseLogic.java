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

        Topic(String name, String... keywords) {
            this.name = name;
            this.keywords = keywords;
        }
    }

    private static final Pattern VERB = Pattern.compile("\\b(show|list|display|see|what|which|tell|check|view|read|get)\\b");
    private static final Pattern PACKAGE_NOUN = Pattern.compile("\\b(packages?|bundles?|plans?)\\b");
    private static final Pattern OFFER_NOUN = Pattern.compile("\\b(offers?|promos?|promotions?)\\b");
    private static final Pattern NOT_BROWSE = Pattern.compile(
            "\\b(buy|purchase|subscribe|activate|balance|usage|used|left|remaining|send|transfer|withdraw|pay)\\b");
    private static final Pattern PRODUCT = Pattern.compile(
            "(\\d+\\s*(mb|gb|kb|k|kwacha|zmw|days?|hrs?|hours?|mins?|minutes?|weeks?|months?))|(^\\s*k\\s?\\d)|(zmw\\s?\\d)",
            Pattern.CASE_INSENSITIVE);

    private UssdBrowseLogic() { }

    /** q must be lower-case, punctuation-free. Null when it is not a read-only "show me ..." request. */
    public static Topic parseTopic(String q) {
        if (q == null || !VERB.matcher(q).find() || NOT_BROWSE.matcher(q).find()) return null;
        if (PACKAGE_NOUN.matcher(q).find()) {
            return new Topic(q.contains("data") || q.contains("internet") ? "data packages" : "packages",
                    "data", "bundle", "bundles", "internet", "package", "packages", "plan", "plans");
        }
        if (OFFER_NOUN.matcher(q).find()) return new Topic("offers", "offer", "offers", "promo", "promotion", "promotions");
        return null;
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
