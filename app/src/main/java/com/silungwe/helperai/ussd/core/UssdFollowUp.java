package com.silungwe.helperai.ussd.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Understands short follow-ups to a USSD menu the app has really read ("1", "I want all network soche",
 * "back", "stop", "show me the options there"). Pure Java. Nothing here touches the phone.
 */
public final class UssdFollowUp {

    public enum Kind { SELECT_NUMBER, SELECT_LABEL, BACK, STOP, REPEAT, DIAL, NONE }

    public static final class Result {
        public final Kind kind;
        public final int number;
        public final String label;

        Result(Kind kind, int number, String label) {
            this.kind = kind;
            this.number = number;
            this.label = label;
        }
    }

    private static final Pattern STOP = Pattern.compile(
            "^(please )?(stop|cancel|exit|quit|close|end|forget it|never ?mind|leave)( it| this| that)?( the)?( ussd| menu| session)?$");
    private static final Pattern BACK = Pattern.compile("^(please )?(go |take me )?(back|previous|return)( one| a step| to the previous)?( menu)?$");
    private static final Pattern REPEAT = Pattern.compile(
            "(show|list|read|display|tell)( me)?( again| them| those| these| the ones| the options| the menu| what)?"
                    + ".*(options?|ones|them|those|menu|list|available|there|inside|in it)"
                    + "|^what( is|s| are)?( available| there| in it| inside)"
                    + "|^(show|list|read) (it|again)$");
    private static final Pattern DIAL = Pattern.compile(
            "(open|use|launch|start) (the )?(phone )?dialer|dial (it|that|this|the code)|let me dial|i will dial|i ll dial");
    private static final Pattern NUMBER = Pattern.compile(
            "^(please )?(i (choose|pick|select|want|ll take|take) |select |choose |pick |press |option |number |go with |take )*(option |number |no )?(\\d{1,2})( please)?$");
    private static final Pattern WORD_NUMBER = Pattern.compile(
            "^(please )?(i (choose|pick|select|want|ll take|take) |select |choose |pick |option |number |the )*"
                    + "(one|two|three|four|five|six|seven|eight|nine|first|second|third|fourth|fifth|sixth|seventh|eighth|ninth)( one| option)?( please)?$");
    private static final Pattern LEAD = Pattern.compile(
            "^((please|ok|okay|now|then|so|and|yes|yeah)\\s+)*"
                    + "((i want to|i would like to|i d like to|i want|i need|i wanna|can i have|can you|could you|let me|let s|lets|give me|get me|"
                    + "select|choose|pick|open|go to|go into|enter|take me to|show me|see|view|check)\\s+)+");
    private static final Set<String> FILLER = new HashSet<>();
    private static final Pattern ACTION = Pattern.compile(
            "\\b(want|select|choose|pick|open|go to|buy|give me|get me|take me)\\b.*\\b(soche|ikali|bundle|data pack|data and voice|airtime loan|option|menu)\\b|\\bussd\\b");

    static {
        for (String s : new String[]{"the", "a", "an", "pack", "packs", "package", "packages", "option", "menu", "one", "please",
                "for", "me", "to", "of", "on", "in", "my", "that", "this", "it"}) FILLER.add(s);
    }

    private UssdFollowUp() { }

    public static String normalize(String input) {
        if (input == null) return "";
        return input.toLowerCase(Locale.ROOT).replace('\'', ' ').replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
    }

    public static Result parse(String input) {
        String q = normalize(input);
        if (q.isEmpty()) return new Result(Kind.NONE, 0, null);
        if (STOP.matcher(q).matches()) return new Result(Kind.STOP, 0, null);
        if (BACK.matcher(q).matches()) return new Result(Kind.BACK, 0, null);
        if (DIAL.matcher(q).find()) return new Result(Kind.DIAL, 0, null);
        Matcher m = NUMBER.matcher(q);
        if (m.matches()) return new Result(Kind.SELECT_NUMBER, Integer.parseInt(m.group(m.groupCount() - 1)), null);
        if (WORD_NUMBER.matcher(q).matches()) return new Result(Kind.SELECT_NUMBER, wordToNumber(q), null);
        if (REPEAT.matcher(q).find() && !q.matches(".*\\b(show|list|read|display) (me )?(the )?(all )?[a-z ]*soche\\b.*")) {
            return new Result(Kind.REPEAT, 0, null);
        }
        String rest = LEAD.matcher(q).replaceFirst("").trim();
        if (rest.length() >= 3 && !rest.equals(q) || rest.length() >= 3 && q.split(" ").length <= 5) {
            return new Result(Kind.SELECT_LABEL, 0, rest);
        }
        return new Result(Kind.NONE, 0, null);
    }

    private static int wordToNumber(String q) {
        String[][] words = {{"one", "first"}, {"two", "second"}, {"three", "third"}, {"four", "fourth"}, {"five", "fifth"},
                {"six", "sixth"}, {"seven", "seventh"}, {"eight", "eighth"}, {"nine", "ninth"}};
        for (int k = 1; k >= 0; k--) {
            for (int i = 0; i < words.length; i++) {
                if (q.matches(".*\\b" + words[i][k] + "\\b.*")) return i + 1;
            }
        }
        return 1;
    }

    /** True when a message sounds like an action on a USSD menu, used only when no menu is open. */
    public static boolean looksLikeUssdAction(String input) {
        return ACTION.matcher(normalize(input)).find();
    }

    private static List<String> tokens(String s) {
        List<String> out = new ArrayList<>();
        for (String t : normalize(s).split(" ")) if (!t.isEmpty() && !FILLER.contains(t)) out.add(t);
        return out;
    }

    private static boolean tokenMatches(String q, String l) {
        if (q.equals(l)) return true;
        if (q.length() >= 4 && l.startsWith(q)) return true;
        return l.length() >= 4 && q.startsWith(l);
    }

    /** The option whose label contains every meaningful word of the query, or null. Ties go to the shortest label. */
    public static UssdOption matchLabel(UssdMenu menu, String query) {
        List<String> q = tokens(query);
        if (q.isEmpty() || menu == null) return null;
        UssdOption best = null;
        int bestLen = Integer.MAX_VALUE;
        for (UssdOption o : menu.options) {
            if (o.navigation) continue;
            List<String> l = tokens(o.label);
            boolean all = true;
            for (String qt : q) {
                boolean found = false;
                for (String lt : l) if (tokenMatches(qt, lt)) { found = true; break; }
                if (!found) { all = false; break; }
            }
            if (all && l.size() < bestLen) {
                best = o;
                bestLen = l.size();
            }
        }
        return best;
    }
}
