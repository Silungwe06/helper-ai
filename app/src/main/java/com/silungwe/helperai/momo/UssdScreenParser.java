package com.silungwe.helperai.momo;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Classifies USSD text and pulls menu options, amounts, numbers and the recipient name out of it. */
public final class UssdScreenParser {
    private UssdScreenParser() {}

    private static final Pattern OPTION = Pattern.compile("^\\s*(\\d{1,2})\\s*[.):\\-]\\s*(.+?)\\s*$");
    private static final Pattern PIN = Pattern.compile("\\b(pin|password|passcode)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ERROR = Pattern.compile(
            "\\b(invalid|incorrect|wrong|failed|failure|error|not registered|insufficient|unable|cannot|can't"
                    + "|try again|timed out|time out|connection problem|mmi|not allowed|blocked|limit exceeded|expired)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CONFIRM_LABEL = Pattern.compile("\\b(confirm|accept|proceed|approve)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern AMOUNT_WORD = Pattern.compile("\\bamount\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER_WORD = Pattern.compile(
            "\\b(number|msisdn|mobile|phone|recipient|receiver)\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern LABELLED_NAME = Pattern.compile(
            "(?i)\\b(?:recipient|receiver|beneficiary|name)\\s*(?:name)?\\s*[:\\-]\\s*([^\\n\\r]+)");
    private static final Pattern TO_NAME = Pattern.compile(
            "(?i)\\bto\\s+([A-Za-z][A-Za-z'.\\- ]{1,60}?)(?=\\s*(?:[\\(\\[,\\-:]|\\d|\\bon\\b|\\bfor\\b|\\bat\\b|\\bwith\\b|\\.\\s|\\n|$))");
    private static final Set<String> NAME_STOP = new HashSet<String>(Arrays.asList(
            "confirm", "continue", "proceed", "authorize", "authorise", "complete", "accept", "send", "pay",
            "cancel", "the", "your", "account", "wallet", "number", "mobile", "enter", "approve", "airtel",
            "money", "mtn", "zamtel", "kwacha", "pin", "continue", "proceed", "us", "you", "me"));

    private static final Pattern PHONE = Pattern.compile("\\+?\\d[\\d\\s-]{7,14}\\d");
    private static final Pattern AMOUNT = Pattern.compile(
            "(?i)(?<![\\d.,])(?:k|zmw|zk|k\\.)?\\s?(\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)(?![\\d])");

    /** Builds a {@link UssdScreen}. {@code hasInput}/{@code passwordInput} come from the dialog's widgets. */
    public static UssdScreen parse(String message, boolean hasInput, boolean passwordInput) {
        String text = message == null ? "" : message.trim();
        List<UssdScreen.Option> options = new ArrayList<UssdScreen.Option>();
        StringBuilder other = new StringBuilder();
        for (String line : text.split("\\r?\\n")) {
            Matcher m = OPTION.matcher(line);
            if (m.matches()) {
                options.add(new UssdScreen.Option(Integer.parseInt(m.group(1)), m.group(2)));
            } else if (!line.trim().isEmpty()) {
                other.append(line.trim()).append('\n');
            }
        }
        String nonOption = other.toString();
        boolean menu = options.size() >= 2;

        UssdScreen.Kind kind;
        if (passwordInput || PIN.matcher(nonOption).find()) {
            kind = UssdScreen.Kind.PIN_PROMPT;
        } else if (menu) {
            boolean confirm = false;
            for (UssdScreen.Option o : options) {
                if (CONFIRM_LABEL.matcher(o.label).find()) { confirm = true; break; }
            }
            kind = confirm ? UssdScreen.Kind.CONFIRM : UssdScreen.Kind.MENU;
        } else if (ERROR.matcher(text).find()) {
            kind = UssdScreen.Kind.ERROR;
        } else if (hasInput) {
            if (AMOUNT_WORD.matcher(nonOption).find()) kind = UssdScreen.Kind.PROMPT_AMOUNT;
            else if (NUMBER_WORD.matcher(nonOption).find()) kind = UssdScreen.Kind.PROMPT_NUMBER;
            else kind = UssdScreen.Kind.UNKNOWN;
        } else {
            kind = UssdScreen.Kind.INFO;
        }
        return new UssdScreen(text, options, hasInput, passwordInput, kind);
    }

    /** Recipient name shown by the provider, or null when none can be found. */
    public static String extractRecipientName(String text) {
        if (text == null) return null;
        Matcher m = LABELLED_NAME.matcher(text);
        while (m.find()) {
            String n = cleanName(m.group(1));
            if (n != null) return n;
        }
        m = TO_NAME.matcher(text);
        while (m.find()) {
            String n = cleanName(m.group(1));
            if (n != null) return n;
        }
        return null;
    }

    private static String cleanName(String raw) {
        if (raw == null) return null;
        String s = raw.replaceAll("[0-9(\\[].*$", " ").replaceAll("[^A-Za-z'.\\- ]", " ")
                .replaceAll("\\s+", " ").trim();
        s = s.replaceAll("[.\\-]+$", "").trim();
        if (s.length() < 3) return null;
        int real = 0;
        for (String w : s.toLowerCase(Locale.ROOT).split(" ")) {
            if (!w.isEmpty() && !NAME_STOP.contains(w)) real++;
        }
        return real == 0 ? null : s;
    }

    private static final Pattern BALANCE_AFTER = Pattern.compile(
            "(?i)balance[^0-9\\n]{0,40}(?:k|zmw|zk)?\\s?(\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)");

    /** The wallet balance printed on a result screen ("Your balance is K150.50"), or null. */
    public static BigDecimal extractBalance(String text) {
        if (text == null) return null;
        Matcher m = BALANCE_AFTER.matcher(text);
        if (!m.find()) return null;
        try {
            return new BigDecimal(m.group(1).replace(",", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static final Pattern WITHDRAW_FROM = Pattern.compile(
            "(?is)withdraw\\s+from\\s+(\\d{3,})\\s+([A-Za-z][A-Za-z'.\\- ]{1,60}?)\\s*(?:Note\\b|\\.\\s|\\n|$)");

    /** Agent name shown on "You are about to withdraw from 0573613848 SHARON MALUNGWE Note: ...", or null. */
    public static String extractAgentName(String text) {
        if (text == null) return null;
        Matcher m = WITHDRAW_FROM.matcher(text);
        if (!m.find()) return null;
        String n = m.group(2).replaceAll("\\s+", " ").trim();
        return n.length() < 2 ? null : n;
    }

    /** Agent number or code shown after "withdraw from", digits only, or null. */
    public static String extractAgentNumber(String text) {
        if (text == null) return null;
        Matcher m = WITHDRAW_FROM.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    /** Amounts mentioned on the screen (phone numbers excluded). */
    public static List<BigDecimal> extractAmounts(String text) {
        List<BigDecimal> out = new ArrayList<BigDecimal>();
        if (text == null) return out;
        String t = PHONE.matcher(text).replaceAll(" ");
        Matcher m = AMOUNT.matcher(t);
        while (m.find()) {
            try {
                out.add(new BigDecimal(m.group(1).replace(",", "")));
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    /** Normalised phone numbers mentioned on the screen. */
    public static List<String> extractNumbers(String text) {
        List<String> out = new ArrayList<String>();
        if (text == null) return out;
        Matcher m = PHONE.matcher(text);
        while (m.find()) {
            String n = PhoneNumbers.normalize(m.group());
            if (n != null) out.add(n);
        }
        return out;
    }
}
