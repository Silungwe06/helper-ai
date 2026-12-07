package com.silungwe.helperai.ussd.core;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Resolves a goal ("balance", "send money") to a stored path and builds safe dial codes. */
public final class UssdNavigationPlanner {

    private static final Pattern VALID_CODE = Pattern.compile("^\\*\\d[0-9*]{0,40}#$");

    public static final class Step {
        public final int number;
        public final String label;
        public final boolean sensitive;

        Step(int number, String label, boolean sensitive) {
            this.number = number;
            this.label = label;
            this.sensitive = sensitive;
        }
    }

    public static final class Plan {
        public final List<Step> steps;
        public final String entryCode;

        Plan(String entryCode, List<Step> steps) {
            this.entryCode = entryCode;
            this.steps = steps;
        }

        public boolean hasSensitiveStep() {
            for (Step s : steps) if (s.sensitive) return true;
            return false;
        }

        /** Steps leading to the menu that CONTAINS the target option. */
        public List<Integer> parentNumbers() {
            List<Integer> out = new ArrayList<>();
            for (int i = 0; i < steps.size() - 1; i++) out.add(steps.get(i).number);
            return out;
        }

        public boolean parentPathHasSensitiveStep() {
            for (int i = 0; i < steps.size() - 1; i++) if (steps.get(i).sensitive) return true;
            return false;
        }

        public Step target() {
            return steps.get(steps.size() - 1);
        }

        public List<Integer> allNumbers() {
            List<Integer> out = new ArrayList<>();
            for (Step s : steps) out.add(s.number);
            return out;
        }
    }

    public enum Match { MATCH, CHANGED, UNREADABLE }

    private UssdNavigationPlanner() { }

    public static boolean isValidUssdCode(String code) {
        return code != null && VALID_CODE.matcher(code).matches();
    }

    /** "*115#" + [1,2] -> "*115*1*2#". Returns null if the entry code or numbers are not acceptable. */
    public static String buildCode(String entryCode, List<Integer> numbers) {
        if (!isValidUssdCode(entryCode)) return null;
        StringBuilder sb = new StringBuilder(entryCode.substring(0, entryCode.length() - 1));
        for (int n : numbers) {
            if (n < 0 || n > 99) return null;
            sb.append('*').append(n);
        }
        sb.append('#');
        String code = sb.toString();
        return isValidUssdCode(code) ? code : null;
    }

    /**
     * Finds the best option path whose labels contain all words of the goal. Only follows stored,
     * readable menus; returns null when the goal is not (yet) learned.
     */
    public static Plan findPlan(String entryCode, List<UssdNodeSnapshot> nodes, String goal) {
        String g = UssdChangeDetector.normalize(goal);
        if (g.isEmpty()) return null;
        String[] words = g.split(" ");
        Plan best = null;
        int bestLen = Integer.MAX_VALUE;
        for (UssdNodeSnapshot node : nodes) {
            for (UssdOption o : node.options) {
                if (o.navigation) continue;
                String label = UssdChangeDetector.normalize(o.label);
                boolean all = true;
                for (String w : words) if (!label.contains(w)) all = false;
                if (!all) continue;
                List<Step> steps = pathSteps(nodes, node.path);
                if (steps == null) continue;
                steps.add(new Step(o.number, o.label, o.sensitive));
                if (steps.size() < bestLen) {
                    bestLen = steps.size();
                    best = new Plan(entryCode, steps);
                }
            }
        }
        // A sensitive menu we never opened can still hold the goal: look at MANUAL placeholders.
        for (UssdNodeSnapshot node : nodes) {
            if (node.kind != UssdMenu.Kind.MANUAL || node.path.isEmpty()) continue;
            String label = UssdChangeDetector.normalize(node.title);
            boolean all = true;
            for (String w : words) if (!label.contains(w)) all = false;
            if (!all) continue;
            List<Step> steps = pathSteps(nodes, UssdNodeSnapshot.parentPath(node.path));
            if (steps == null) continue;
            String last = node.path.substring(node.path.lastIndexOf('/') + 1);
            steps.add(new Step(Integer.parseInt(last), node.title, true));
            if (steps.size() < bestLen) {
                bestLen = steps.size();
                best = new Plan(entryCode, steps);
            }
        }
        return best;
    }

    private static List<Step> pathSteps(List<UssdNodeSnapshot> nodes, String path) {
        List<Step> steps = new ArrayList<>();
        if (path.isEmpty()) return steps;
        String[] parts = path.split("/");
        String current = "";
        for (String p : parts) {
            UssdNodeSnapshot parent = find(nodes, current);
            if (parent == null) return null;
            int n = Integer.parseInt(p);
            UssdOption opt = null;
            for (UssdOption o : parent.options) if (o.number == n) opt = o;
            if (opt == null) return null;
            steps.add(new Step(n, opt.label, opt.sensitive));
            current = UssdNodeSnapshot.childPath(current, n);
        }
        return steps;
    }

    private static UssdNodeSnapshot find(List<UssdNodeSnapshot> nodes, String path) {
        for (UssdNodeSnapshot n : nodes) if (n.path.equals(path)) return n;
        return null;
    }

    /** Never trust a stored path blindly: does the LIVE menu still offer the expected option? */
    public static Match verifyLive(UssdMenu live, int expectedNumber, String expectedLabel) {
        if (live == null || !live.isReliablyReadable()) return Match.UNREADABLE;
        UssdOption o = live.optionByNumber(expectedNumber);
        if (o == null) return Match.CHANGED;
        return o.key().equals(UssdChangeDetector.normalize(expectedLabel)) ? Match.MATCH : Match.CHANGED;
    }
}
