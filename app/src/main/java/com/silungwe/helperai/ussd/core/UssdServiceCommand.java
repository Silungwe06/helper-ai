package com.silungwe.helperai.ussd.core;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses "add USSD service Ikali Data and Voice code *117#" (typed, or spoken as "star one one seven hash").
 * Pure Java. A service is only an entry code; its menus are always read live from the phone.
 */
public final class UssdServiceCommand {

    public final String name;
    public final String code;
    /** True when the code came from the built-in list of well-known entry codes rather than from the user. */
    public final boolean codeFromBuiltIn;

    private UssdServiceCommand(String name, String code, boolean builtIn) {
        this.name = name;
        this.code = code;
        this.codeFromBuiltIn = builtIn;
    }

    private static final Pattern ADD = Pattern.compile("\\b(add|save|set up|setup|register|create)\\b");
    private static final Pattern CODE = Pattern.compile("\\*[0-9*]*[0-9]#?");
    private static final String[] DIGITS = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine"};

    /** Entry codes published by the operators themselves. Airtel Zambia: dial *117# and choose 1 for Ikali. */
    private static String wellKnown(String lowerName) {
        if (lowerName.contains("ikali")) return "*117#";
        return null;
    }

    /** Null when the text is not an "add a USSD service" request. */
    public static UssdServiceCommand parse(String input) {
        if (input == null) return null;
        String s = input.toLowerCase(Locale.ROOT).trim();
        if (!ADD.matcher(s).find()) return null;
        boolean mentionsUssd = s.contains("ussd") || s.contains("service") || s.contains("code") || s.contains("ikali");
        if (!mentionsUssd) return null;

        String spoken = s.replaceAll("\\b(star|asterisk)\\b", "*").replaceAll("\\b(hash|hashtag|pound|sharp)\\b", "#");
        for (int d = 0; d < DIGITS.length; d++) spoken = spoken.replaceAll("\\b" + DIGITS[d] + "\\b", String.valueOf(d));
        // Collapse spaces inside a code: "* 1 1 7 #" -> "*117#"
        Matcher gap = Pattern.compile("\\*[0-9* ]+#?").matcher(spoken);
        StringBuilder collapsed = new StringBuilder();
        int last = 0;
        while (gap.find()) {
            collapsed.append(spoken, last, gap.start()).append(gap.group().replace(" ", ""));
            last = gap.end();
        }
        collapsed.append(spoken.substring(last));
        spoken = collapsed.toString();

        String code = null;
        Matcher m = CODE.matcher(spoken);
        if (m.find()) {
            code = m.group();
            if (!code.endsWith("#")) code += "#";
        }

        // The name: what follows "add [ussd] [service]" up to the word "code"/"with"/"using"/"at"/the code itself.
        String name = spoken;
        name = name.replaceFirst("^.*?\\b(add|save|set up|setup|register|create)\\b", "");
        name = name.replaceAll("\\*[0-9*]*#?", " ");
        name = name.replaceAll("\\b(ussd|service|code|number|menu|for|the|a|new|to|my|helper|ai|please|using|with|at|is|as)\\b", " ");
        name = name.replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
        if (name.isEmpty()) return null;

        boolean builtIn = false;
        if (code == null) {
            code = wellKnown(name);
            builtIn = code != null;
        }
        if (code == null || !UssdNavigationPlanner.isValidUssdCode(code)) return null;
        return new UssdServiceCommand(titleCase(name), code, builtIn);
    }

    private static String titleCase(String s) {
        StringBuilder sb = new StringBuilder();
        for (String w : s.split(" ")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            boolean small = w.equals("and") || w.equals("of");
            sb.append(small ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1));
        }
        return sb.toString();
    }
}
