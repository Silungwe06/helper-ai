package com.silungwe.helperai.ussd.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns raw USSD text into structured menu data. Pure Java, no Android dependencies. */
public final class UssdMenuParser {

    private static final Pattern STRICT = Pattern.compile("^\\s*(\\d{1,2})\\s*[.):\\-]\\s*(\\S.*?)\\s*$");
    private static final Pattern LOOSE = Pattern.compile("^\\s*(\\d{1,2})\\s+(\\S.*?)\\s*$");
    private static final Pattern ERROR_WORDS = Pattern.compile(
            "\\b(invalid|failed|failure|error|not available|unavailable|try again|unable|connection problem|"
                    + "mmi|not allowed|not registered|unknown application|insufficient)\\b");
    private static final Pattern CONFIRM_WORDS = Pattern.compile(
            "\\b(confirm|are you sure|do you want to|press 1 to|reply 1 to|accept|authorise|authorize)\\b");
    private static final Pattern INPUT_WORDS = Pattern.compile(
            "\\b(enter|type|provide|key in|input|reply with|send the|number of|amount)\\b");
    private static final Pattern YES_NO = Pattern.compile("^(yes|no|ok|confirm|accept|cancel|decline)$");

    private UssdMenuParser() { }

    public static UssdMenu parse(String rawText) {
        String raw = rawText == null ? "" : rawText.replace("\r", "").trim();
        if (raw.isEmpty()) {
            return new UssdMenu("", new ArrayList<UssdOption>(), UssdMenu.Kind.EMPTY, raw);
        }
        String[] lines = raw.split("\n");
        List<String> titleLines = new ArrayList<>();
        List<UssdOption> options = extract(lines, STRICT, titleLines);
        if (options.size() < 2) {
            titleLines.clear();
            List<UssdOption> loose = extract(lines, LOOSE, titleLines);
            if (loose.size() >= 2) options = loose;
            else titleLines.clear();
        }
        String title = titleLines.isEmpty() ? "" : join(titleLines);
        if (title.length() > 120) title = title.substring(0, 120);

        String lower = raw.toLowerCase(Locale.ROOT);
        UssdMenu.Kind kind;
        if (options.size() >= 2) {
            kind = allYesNo(options) ? UssdMenu.Kind.CONFIRMATION : UssdMenu.Kind.MENU;
        } else if (UssdSecurityManager.mentionsPin(lower)) {
            kind = UssdMenu.Kind.PIN_PROMPT;
        } else if (ERROR_WORDS.matcher(lower).find()) {
            kind = UssdMenu.Kind.ERROR;
        } else if (CONFIRM_WORDS.matcher(lower).find()) {
            kind = UssdMenu.Kind.CONFIRMATION;
        } else if (INPUT_WORDS.matcher(lower).find()) {
            kind = UssdMenu.Kind.INPUT_PROMPT;
        } else {
            kind = UssdMenu.Kind.INFO;
        }
        if (kind != UssdMenu.Kind.MENU) options = new ArrayList<>(options.size() >= 2 ? options : new ArrayList<UssdOption>());
        if (title.isEmpty() && kind != UssdMenu.Kind.MENU) title = raw.length() > 120 ? raw.substring(0, 120) : raw;
        return new UssdMenu(title, options, kind, raw);
    }

    private static List<UssdOption> extract(String[] lines, Pattern p, List<String> titleLines) {
        List<UssdOption> out = new ArrayList<>();
        boolean started = false;
        for (String line : lines) {
            Matcher m = p.matcher(line);
            if (m.matches()) {
                started = true;
                String label = m.group(2).trim();
                out.add(new UssdOption(Integer.parseInt(m.group(1)), label,
                        UssdSecurityManager.isSensitiveLabel(label), UssdSecurityManager.isNavigationLabel(label)));
            } else if (!started && !line.trim().isEmpty()) {
                titleLines.add(line.trim());
            }
        }
        return out;
    }

    private static boolean allYesNo(List<UssdOption> options) {
        for (UssdOption o : options) {
            if (!YES_NO.matcher(UssdChangeDetector.normalize(o.label)).matches()) return false;
        }
        return true;
    }

    private static String join(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (String s : parts) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(s);
        }
        return sb.toString();
    }
}
