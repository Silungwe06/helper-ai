package com.silungwe.helperai.momo;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recognises mid-conversation corrections to a transaction that is already being collected
 * ("actually make it 300", "use my Airtel SIM", "they're on MTN"). Pure Java.
 */
public final class TransactionUpdates {
    private TransactionUpdates() {}

    public static final class Update {
        public BigDecimal newAmount;
        public MobileNetwork newSender = MobileNetwork.UNKNOWN;
        public MobileNetwork newRecipientNetwork = MobileNetwork.UNKNOWN;

        public boolean any() {
            return newAmount != null || newSender.isKnown() || newRecipientNetwork.isKnown();
        }
    }

    private static final String NET = "(airtel|mtn|zamtel)";
    private static final Pattern A_CHANGE = Pattern.compile(
            "\\b(?:make|change|set|update)\\s+(?:it|that|this|the amount|amount)\\s+(?:to|into)\\s+(.+)$");
    private static final Pattern A_MAKE = Pattern.compile("\\bmake it\\s+(.+)$");
    private static final Pattern A_ACTUALLY = Pattern.compile(
            "^(?:actually|no|wait|sorry|oops|i meant|i mean)\\b[ ,]*"
                    + "(?:make it |send |it should be |it's |its |let's do |let us do )?(.+)$");
    private static final Pattern S_USE = Pattern.compile("\\buse\\s+(?:my\\s+|the\\s+|an?\\s+)?" + NET + "\\b");
    private static final Pattern S_FROM = Pattern.compile(
            "\\b(?:from|using|via|through|with)\\s+(?:my\\s+|the\\s+)?" + NET + "\\b");
    private static final Pattern S_SIM = Pattern.compile("\\b" + NET + "\\s+(?:sim|line)\\b");
    private static final Pattern R_NET = Pattern.compile(
            "\\b(?:they(?:'re| are)|he(?:'s| is)|she(?:'s| is)|recipient(?:'s| is)?|number is|(?:is|are) on)\\s+"
                    + "(?:on\\s+|an?\\s+)?" + NET + "\\b");
    private static final Pattern ORDINAL = Pattern.compile("\\b(first|second|third|fourth|fifth|contact|one of)\\b");

    public static Update parse(String raw) {
        Update u = new Update();
        if (raw == null) return u;
        String t = raw.toLowerCase(Locale.ROOT).replace('\u2019', '\'')
                .replaceAll("[?!;:]", " ").replaceAll("(?<!\\d)[.,]|[.,](?!\\d)", " ")
                .replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) return u;

        // Amount
        Matcher m = A_CHANGE.matcher(t);
        if (m.find()) u.newAmount = amountFrom(m.group(1), true);
        if (u.newAmount == null) {
            m = A_MAKE.matcher(t);
            if (m.find()) u.newAmount = amountFrom(m.group(1), true);
        }
        if (u.newAmount == null) {
            m = A_ACTUALLY.matcher(t);
            if (m.find()) u.newAmount = amountFrom(m.group(1), false);
        }

        // Source SIM (explicit wording only)
        m = S_USE.matcher(t);
        if (m.find()) u.newSender = MobileNetwork.fromText(m.group(1));
        if (!u.newSender.isKnown()) {
            m = S_FROM.matcher(t);
            if (m.find()) u.newSender = MobileNetwork.fromText(m.group(1));
        }
        if (!u.newSender.isKnown()) {
            m = S_SIM.matcher(t);
            if (m.find()) u.newSender = MobileNetwork.fromText(m.group(1));
        }

        // Recipient network
        m = R_NET.matcher(t);
        if (m.find()) u.newRecipientNetwork = MobileNetwork.fromText(m.group(1));
        return u;
    }

    /**
     * @param lenient true after "make it" / "change it to": word amounts allowed. When false
     *                (a bare "actually ...") the text must contain a digit or a currency word, so
     *                "actually the second one" can never become an amount.
     */
    private static BigDecimal amountFrom(String s, boolean lenient) {
        String t = s.trim();
        if (t.isEmpty() || t.split(" ").length > 5) return null;
        if (ORDINAL.matcher(t).find()) return null;
        if (t.matches(".*\\b(airtel|mtn|zamtel)\\b.*")) return null;
        if (t.replaceAll("[^0-9]", "").length() >= 7) return null; // a phone number, not an amount
        boolean cue = t.matches(".*\\d.*") || t.matches(".*\\b(kwacha|zmw|zk)\\b.*");
        if (!lenient && !cue) return null;
        BigDecimal a = TransactionIntentParser.parseAmountAnswer(t);
        return (a != null && a.signum() > 0) ? a : null;
    }
}
