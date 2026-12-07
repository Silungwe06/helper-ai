package com.silungwe.helperai.momo;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small pure-Java helpers that stop the money dialogue from trapping the user. */
public final class ConversationGuards {
    private ConversationGuards() {}

    private static final Set<String> FILLER = new HashSet<String>(Arrays.asList(
            "bro", "bruh", "brah", "brother", "sis", "sista", "boss", "dude", "mate", "fam",
            "guy", "please", "pls", "plz", "abeg", "my", "the", "one"));

    private static final Pattern CHAT_START = Pattern.compile(
            "^(how|what|whats|what's|why|who|whom|when|where|tell me|can you|could you|would you|"
                    + "do you|does it|are you|is it|is there|explain|define|describe|translate|"
                    + "open|launch|play|remind|search|google|sing|joke|help)\\b.*");
    private static final Pattern CHAT_ANYWHERE = Pattern.compile(
            ".*\\b(are you|do you|can you|your name|who made you|how smart)\\b.*");
    private static final Pattern LETTER = Pattern.compile(
            "\\b(?:starts?|starting|begins?|beginning|names?|ones?|contacts?|those)?\\s*with\\s+"
                    + "(?:the\\s+)?(?:letter\\s+)?([a-z])\\b");
    private static final Pattern LETTER2 = Pattern.compile("\\b(?:starts?|starting|begins?|beginning)\\s+(?:with\\s+)?"
            + "(?:the\\s+)?(?:letter\\s+)?([a-z])\\b");
    private static final Pattern LETTER_ONLY = Pattern.compile("^(?:the\\s+)?(?:letter\\s+)?([a-z])$");

    private static String clean(String raw) {
        return raw == null ? "" : raw.toLowerCase(Locale.ROOT).replaceAll("[?!.,;:]", " ")
                .replaceAll("\\s+", " ").trim();
    }

    /** True when the text is a general question or command rather than an answer to the money dialogue. */
    public static boolean isChatQuestion(String raw) {
        String t = clean(raw);
        if (t.isEmpty()) return false;
        if (t.startsWith("show me the") || t.startsWith("list ")) return false; // contact listing
        return CHAT_START.matcher(t).matches() || CHAT_ANYWHERE.matcher(t).matches();
    }

    /** "show me the ones with M", "starting with letter b", "m" -> "m"; otherwise null. */
    public static String parseLetterFilter(String raw) {
        String t = clean(raw);
        Matcher m = LETTER.matcher(t);
        if (m.find()) return m.group(1);
        m = LETTER2.matcher(t);
        if (m.find()) return m.group(1);
        m = LETTER_ONLY.matcher(t);
        if (m.matches() && !t.equals("a") && !t.equals("i")) return m.group(1);
        return null;
    }

    /** Removes filler words ("bro", "please") from a spoken name; never returns an empty result. */
    public static String stripFiller(String name) {
        if (name == null) return null;
        StringBuilder sb = new StringBuilder();
        for (String w : name.trim().split("\\s+")) {
            if (w.isEmpty() || FILLER.contains(w.toLowerCase(Locale.ROOT))) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(w);
        }
        return sb.length() == 0 ? name.trim() : sb.toString();
    }

    /** True when any word of {@code name} starts with {@code letter}. */
    public static boolean hasWordStartingWith(String name, String letter) {
        if (name == null || letter == null || letter.isEmpty()) return false;
        char c = Character.toLowerCase(letter.charAt(0));
        for (String w : name.toLowerCase(Locale.ROOT).split("[^\\p{L}0-9]+")) {
            if (!w.isEmpty() && w.charAt(0) == c) return true;
        }
        return false;
    }

    /** "none of them", "neither", "someone else", "another one". */
    public static boolean isNoneOfThem(String raw) {
        String t = clean(raw);
        return t.matches(".*\\b(none|neither|nobody|someone else|somebody else|another|different|not them|wrong)\\b.*");
    }
}
