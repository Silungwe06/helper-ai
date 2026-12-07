package com.silungwe.helperai.ussd.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Compares a stored option list with a live one. */
public final class UssdChangeDetector {

    public static final class UssdChange {
        public final List<String> added = new ArrayList<>();
        public final List<String> removed = new ArrayList<>();
        public final List<String> renumbered = new ArrayList<>();
        public final List<String> relabelled = new ArrayList<>();

        public boolean isEmpty() {
            return added.isEmpty() && removed.isEmpty() && renumbered.isEmpty() && relabelled.isEmpty();
        }

        public String summary() {
            if (isEmpty()) return "no changes";
            StringBuilder sb = new StringBuilder();
            part(sb, "added", added);
            part(sb, "removed", removed);
            part(sb, "renumbered", renumbered);
            part(sb, "renamed", relabelled);
            return sb.toString();
        }

        private static void part(StringBuilder sb, String name, List<String> items) {
            if (items.isEmpty()) return;
            if (sb.length() > 0) sb.append("; ");
            sb.append(name).append(": ").append(String.join(", ", items));
        }
    }

    private UssdChangeDetector() { }

    public static String normalize(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
    }

    public static UssdChange diff(List<UssdOption> oldOpts, List<UssdOption> newOpts) {
        UssdChange change = new UssdChange();
        Map<String, UssdOption> oldByKey = new HashMap<>();
        Map<String, UssdOption> newByKey = new HashMap<>();
        for (UssdOption o : oldOpts) oldByKey.put(o.key(), o);
        for (UssdOption o : newOpts) newByKey.put(o.key(), o);

        List<UssdOption> unmatchedOld = new ArrayList<>();
        for (UssdOption o : oldOpts) {
            UssdOption now = newByKey.get(o.key());
            if (now == null) unmatchedOld.add(o);
            else if (now.number != o.number) {
                change.renumbered.add(o.label + " " + o.number + "->" + now.number);
            }
        }
        List<UssdOption> unmatchedNew = new ArrayList<>();
        for (UssdOption o : newOpts) if (!oldByKey.containsKey(o.key())) unmatchedNew.add(o);

        // Same number, different text = renamed option.
        List<UssdOption> stillNew = new ArrayList<>(unmatchedNew);
        for (UssdOption o : unmatchedOld) {
            UssdOption sameNumber = null;
            for (UssdOption n : stillNew) if (n.number == o.number) sameNumber = n;
            if (sameNumber != null) {
                change.relabelled.add(o.label + " => " + sameNumber.label);
                stillNew.remove(sameNumber);
            } else {
                change.removed.add(o.label);
            }
        }
        for (UssdOption n : stillNew) change.added.add(n.label);
        return change;
    }

    /** Jaccard similarity of the option labels of two menus, 0..1. */
    public static double similarity(List<UssdOption> a, List<UssdOption> b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        java.util.HashSet<String> sa = new java.util.HashSet<>();
        java.util.HashSet<String> sb = new java.util.HashSet<>();
        for (UssdOption o : a) sa.add(o.key());
        for (UssdOption o : b) sb.add(o.key());
        int inter = 0;
        for (String k : sa) if (sb.contains(k)) inter++;
        int union = sa.size() + sb.size() - inter;
        return union == 0 ? 0 : (double) inter / union;
    }
}
