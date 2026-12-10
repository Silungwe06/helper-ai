package com.silungwe.helperai.ussd.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Matches what the user said ("buy ikali for K2", "data pack K5 daily") against the USSD menus the app has
 * already saved, and finds the option (and the route to it) that fits best. Pure Java: it only reads stored
 * data. It never selects anything; callers decide what to do with the result.
 */
public final class UssdIntentMatcher {

    public static final class Request {
        public final String text;
        /** Each group holds words that mean the same thing (minutes / voice / calls). */
        public final List<List<String>> keywordGroups;
        public final String price;   // digits only, e.g. "2" for K2; null if none
        public final String size;    // e.g. "500mb"; null if none
        public final String period;  // "day", "week" or "month"; null if none
        public final boolean buyish;

        Request(String text, List<List<String>> groups, String price, String size, String period, boolean buyish) {
            this.text = text;
            this.keywordGroups = groups;
            this.price = price;
            this.size = size;
            this.period = period;
            this.buyish = buyish;
        }

        public boolean hasSpecifics() {
            return price != null || size != null || period != null;
        }

        /** Worth matching against stored menus: names something specific (a price, size or period). */
        public boolean worthMatching() {
            return hasSpecifics() && (!keywordGroups.isEmpty() || buyish);
        }
    }

    public static final class Candidate {
        /** Menu that holds the option: numbers to type from the entry code to reach it. */
        public final List<Integer> parentNumbers;
        /** Labels of the options followed to reach that menu. */
        public final List<String> parentLabels;
        public final UssdOption option;
        public final int score;
        /** How many of price / size / period the option label (or its route) matched. */
        public final int specificHits;
        public final int keywordHits;

        Candidate(List<Integer> parentNumbers, List<String> parentLabels, UssdOption option, int score,
                  int specificHits, int keywordHits) {
            this.parentNumbers = parentNumbers;
            this.parentLabels = parentLabels;
            this.option = option;
            this.score = score;
            this.specificHits = specificHits;
            this.keywordHits = keywordHits;
        }

        public List<Integer> fullNumbers() {
            List<Integer> all = new ArrayList<>(parentNumbers);
            all.add(option.number);
            return all;
        }

        public String trail() {
            StringBuilder sb = new StringBuilder();
            for (String l : parentLabels) sb.append(l).append(" > ");
            return sb.append(option.label).toString();
        }
    }

    private static final Pattern PRICE_A = Pattern.compile("\\b(?:k|zmw|zk|kwacha)\\s?(\\d{1,5})\\b");
    private static final Pattern PRICE_B = Pattern.compile("\\b(\\d{1,5})\\s?(?:kwacha|zmw|zk)\\b");
    private static final Pattern SIZE = Pattern.compile("\\b(\\d{1,4})\\s?(mb|gb)\\b");
    private static final Pattern DAY = Pattern.compile("\\b(daily|day|24 ?hours?|24 ?hrs?|today)\\b");
    private static final Pattern WEEK = Pattern.compile("\\b(weekly|week|7 ?days?)\\b");
    private static final Pattern MONTH = Pattern.compile("\\b(monthly|month|30 ?days?)\\b");
    private static final Pattern BUYISH = Pattern.compile("\\b(buy|get|want|need|give|take|purchase|subscribe|load|activate)\\b");

    private static final Set<String> STOP = new HashSet<>(Arrays.asList(
            "buy", "buying", "get", "want", "need", "would", "like", "to", "for", "me", "i", "a", "an", "the", "please",
            "show", "give", "take", "some", "of", "my", "on", "with", "and", "or", "k", "zmw", "zk", "kwacha", "airtel",
            "option", "number", "is", "it", "can", "you", "could", "let", "lets", "s", "now", "then", "ok", "okay",
            "yes", "in", "at", "from", "this", "that", "plan", "plans", "pack", "packs", "package", "packages",
            "bundle", "bundles", "offer", "offers", "ussd", "menu", "ll", "d", "am", "going", "will", "have"));

    private UssdIntentMatcher() { }

    public static Request parse(String input) {
        String t = UssdChangeDetector.normalize(input);
        boolean buyish = BUYISH.matcher(t).find();
        String rest = t;
        String price = null;
        Matcher m = PRICE_A.matcher(rest);
        if (m.find()) {
            price = m.group(1);
            rest = rest.substring(0, m.start()) + " " + rest.substring(m.end());
        } else {
            m = PRICE_B.matcher(rest);
            if (m.find()) {
                price = m.group(1);
                rest = rest.substring(0, m.start()) + " " + rest.substring(m.end());
            }
        }
        String size = null;
        m = SIZE.matcher(rest);
        if (m.find()) {
            size = m.group(1) + m.group(2);
            rest = rest.substring(0, m.start()) + " " + rest.substring(m.end());
        }
        String period = null;
        if (DAY.matcher(rest).find()) { period = "day"; rest = DAY.matcher(rest).replaceAll(" "); }
        else if (WEEK.matcher(rest).find()) { period = "week"; rest = WEEK.matcher(rest).replaceAll(" "); }
        else if (MONTH.matcher(rest).find()) { period = "month"; rest = MONTH.matcher(rest).replaceAll(" "); }

        List<List<String>> groups = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String tok : rest.split(" ")) {
            if (tok.length() < 2 || STOP.contains(tok) || tok.matches("\\d+")) continue;
            List<String> g = expand(tok);
            if (seen.add(g.get(0))) groups.add(g);
        }
        return new Request(t, groups, price, size, period, buyish);
    }

    static List<String> expand(String tok) {
        switch (tok) {
            case "ikali": case "ikhali": case "ikaly": case "ikalli": case "kali":
                return Arrays.asList("ikali", "kali");
            case "soche": case "soce": case "sochee": case "sauche": case "soshe":
                return Arrays.asList("soche");
            case "minute": case "minutes": case "min": case "mins": case "call": case "calls": case "talk":
            case "talktime": case "voice":
                return Arrays.asList("minute", "min", "voice", "call", "talk");
            case "data": case "internet": case "mb": case "gb": case "browsing": case "browse": case "surf":
                return Arrays.asList("data", "internet", "mb", "gb");
            case "sms": case "text": case "texts":
                return Arrays.asList("sms", "text");
            default:
                return Collections.singletonList(tok);
        }
    }

    /**
     * Options across all stored menus ranked by how well they fit the request. Only stored, routable options
     * are considered; options that look like send/pay/loan/PIN style transactions are never offered.
     */
    public static List<Candidate> rank(Request req, List<UssdNodeSnapshot> nodes, int max) {
        Map<String, UssdNodeSnapshot> byPath = new HashMap<>();
        for (UssdNodeSnapshot n : nodes) byPath.put(n.path, n);
        List<Candidate> out = new ArrayList<>();
        for (UssdNodeSnapshot node : nodes) {
            if (node.kind == UssdMenu.Kind.MANUAL) continue;
            List<Integer> nums = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            if (!route(byPath, node.path, nums, labels)) continue;
            String ancestors = UssdChangeDetector.normalize(String.join(" ", labels) + " " + node.title);
            for (UssdOption o : node.options) {
                if (o.navigation || UssdSecurityManager.isBrowseBlocked(o.label)) continue;
                Candidate c = score(req, nums, labels, ancestors, o);
                if (c != null) out.add(c);
            }
        }
        Collections.sort(out, new Comparator<Candidate>() {
            @Override
            public int compare(Candidate a, Candidate b) {
                if (a.score != b.score) return b.score - a.score;
                return a.parentNumbers.size() - b.parentNumbers.size();
            }
        });
        return out.size() > max ? new ArrayList<>(out.subList(0, max)) : out;
    }

    /** Confident enough to go there without asking: it matched something specific and clearly beats the rest. */
    public static boolean isConfident(Request req, List<Candidate> ranked) {
        if (ranked.isEmpty()) return false;
        Candidate top = ranked.get(0);
        if (req.hasSpecifics() && top.specificHits < 1) return false;
        if (!req.keywordGroups.isEmpty() && top.keywordHits < 1) return false;
        return ranked.size() == 1 || top.score - ranked.get(1).score >= 3;
    }

    // ------------------------------------------------------------------ internals

    private static Candidate score(Request req, List<Integer> nums, List<String> labels, String ancestors, UssdOption o) {
        String label = UssdChangeDetector.normalize(o.label);
        String[] tokens = label.split(" ");
        int score = 0;
        int kwHits = 0;
        for (List<String> group : req.keywordGroups) {
            int best = 0;
            for (String alt : group) best = Math.max(best, tokenHit(alt, tokens, ancestors));
            if (best > 0) kwHits++;
            score += best;
        }
        int specific = 0;
        if (req.price != null) {
            if (hasPrice(label, req.price)) { score += 10; specific++; }
            else if (PRICE_A.matcher(label).find() || PRICE_B.matcher(label).find()) score -= 2;
        }
        if (req.size != null) {
            if (label.replace(" ", "").contains(req.size)) { score += 6; specific++; }
        }
        if (req.period != null && periodIn(label + " " + ancestors, req.period)) {
            score += 4;
            specific++;
        }
        if (!req.keywordGroups.isEmpty() && kwHits == 0) return null;
        if (req.keywordGroups.isEmpty() && specific == 0) return null;
        if (score <= 0) return null;
        return new Candidate(new ArrayList<>(nums), new ArrayList<>(labels), o, score, specific, kwHits);
    }

    private static int tokenHit(String alt, String[] labelTokens, String ancestors) {
        int best = 0;
        for (String t : labelTokens) {
            if (t.isEmpty()) continue;
            if (t.equals(alt)) return 3;
            if (alt.length() >= 3 && t.length() >= 3 && (t.startsWith(alt) || alt.startsWith(t))) best = Math.max(best, 3);
            else if (alt.length() >= 4 && editDistance(alt, t) <= 1) best = Math.max(best, 2);
        }
        if (best == 0 && ancestors.contains(alt)) best = 1;
        return best;
    }

    private static boolean hasPrice(String normLabel, String price) {
        return Pattern.compile("\\b(?:k|zmw|zk)\\s?" + price + "\\b|\\b" + price + "\\s?(?:kwacha|zmw|zk)\\b")
                .matcher(normLabel).find();
    }

    private static boolean periodIn(String text, String period) {
        switch (period) {
            case "day": return DAY.matcher(text).find();
            case "week": return WEEK.matcher(text).find();
            default: return MONTH.matcher(text).find();
        }
    }

    /** Numbers and labels along the stored route to the menu at {@code path}; false if any step is unknown. */
    private static boolean route(Map<String, UssdNodeSnapshot> byPath, String path, List<Integer> nums, List<String> labels) {
        if (path.isEmpty()) return true;
        String current = "";
        for (String part : path.split("/")) {
            UssdNodeSnapshot parent = byPath.get(current);
            if (parent == null) return false;
            int n;
            try {
                n = Integer.parseInt(part);
            } catch (NumberFormatException e) {
                return false;
            }
            UssdOption found = null;
            for (UssdOption o : parent.options) if (o.number == n) found = o;
            if (found == null || found.navigation) return false;
            nums.add(n);
            labels.add(found.label);
            current = UssdNodeSnapshot.childPath(current, n);
        }
        return true;
    }

    static int editDistance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev; prev = cur; cur = tmp;
        }
        return prev[b.length()];
    }

    /** Lower-cased helper for callers that only need the words. */
    public static String words(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
