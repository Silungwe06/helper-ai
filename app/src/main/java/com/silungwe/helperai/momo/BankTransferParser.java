package com.silungwe.helperai.momo;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Understands "Send K50 to Zanaco", "Transfer 200 to my Absa account 123456789" and friends.
 * Pure Java. Amounts reuse {@link TransactionIntentParser}; account numbers are never mistaken for
 * amounts, and a mobile number means a mobile money transfer, not a bank transfer.
 */
public final class BankTransferParser {
    private BankTransferParser() {}

    private static final Pattern VERB = Pattern.compile("\\b(send|transfer|pay|remit|deposit|wire)\\b");
    private static final Pattern CUE = Pattern.compile(
            "\\b(money|kwacha|zmw|zk|transfer|pay|payment|account|deposit)\\b");
    private static final Pattern GENERIC_BANK = Pattern.compile(
            "\\bbank (transfer|account)\\b|\\bto (my |a |the )?bank\\b");
    private static final Pattern ACCT_CUE = Pattern.compile(
            "\\b(?:account|acc|a/c)(?:\\s*(?:number|no|num|#))?\\W{0,3}(\\d[\\d -]{3,22}\\d)");
    private static final Pattern RUN = Pattern.compile("\\d{6,}");
    private static final Pattern USE_INSTEAD = Pattern.compile("\\buse\\s+(.+?)\\s+instead of\\b");
    private static final Pattern SWITCH = Pattern.compile(
            "\\b(?:switch to|change (?:it |the bank )?to|make it|actually use|use|rather)\\s+(.+)$");

    /** Returns a bank-transfer intent, or null when the text is not one. */
    public static BankTransferIntent parse(String raw, BankDirectory dir) {
        if (raw == null) return null;
        String lower = raw.toLowerCase(Locale.ROOT).replace('\u2019', '\'');
        if (!VERB.matcher(lower).find()) return null;

        BankDirectory.Match m = dir.findInText(lower);
        if (m == null && !GENERIC_BANK.matcher(lower).find()) return null;

        String work = lower;
        if (m != null) work = work.substring(0, m.start) + " " + work.substring(m.end);

        // 1. Account number: an explicit "account ..." cue wins, even for a 10-digit number.
        String account = null;
        Matcher a = ACCT_CUE.matcher(work);
        if (a.find()) {
            account = a.group(1).replaceAll("[^0-9]", "");
            work = work.substring(0, a.start(1)) + " " + work.substring(a.end(1));
        } else {
            Matcher r = RUN.matcher(work);
            int runs = 0;
            String only = null;
            while (r.find()) {
                runs++;
                if (only == null) only = r.group();
            }
            if (runs >= 1 && only != null) {
                if (TransactionIntentParser.parsePhoneNumber(work) != null && only.length() <= 12
                        && PhoneNumbers.normalize(only) != null) {
                    return null; // a mobile number: this is a mobile money transfer
                }
                boolean otherNumber = work.replace(only, " ").matches(".*\\d.*");
                if (only.length() >= 9 || otherNumber) {
                    account = only;
                    work = work.replace(only, " ");
                }
            }
        }

        // 2. Amount, from what is left.
        String forAmount = work.replaceAll("\\b(account|bank|my|this|that)\\b", " ").replaceAll("\\s+", " ");
        TransactionIntent ti = TransactionIntentParser.parse(forAmount);
        java.math.BigDecimal amount = ti == null ? null : ti.amount;

        if (amount == null && !CUE.matcher(lower).find() && m == null) return null;
        if (amount == null && !CUE.matcher(lower).find()) return null; // "send an email to Absa"

        BankTransferIntent out = new BankTransferIntent();
        out.bank = m == null ? null : m.bank;
        out.amount = amount;
        out.accountNumber = account;
        return out;
    }

    /** A standalone answer with an account number ("123456789", "the account is 4590 8001 0018"). */
    public static String parseAccountAnswer(String raw) {
        if (raw == null) return null;
        String t = raw.toLowerCase(Locale.ROOT)
                .replaceAll("\\b(the|my|account|number|no|is|it's|its|acc|a/c)\\b", " ")
                .replaceAll("[:#.,]", " ").replaceAll("\\s+", " ").trim();
        if (!t.matches("^[0-9][0-9 -]{4,28}$")) return null;
        String digits = t.replaceAll("[^0-9]", "");
        return digits.length() >= 6 && digits.length() <= 20 ? digits : null;
    }

    /** "Actually use Absa instead of Zanaco" / "switch to Stanbic": the new bank, or null. */
    public static BankDirectory.Bank parseBankChange(String raw, BankDirectory dir) {
        if (raw == null) return null;
        String t = raw.toLowerCase(Locale.ROOT).replaceAll("[?!;:,]", " ").replaceAll("\\s+", " ").trim();
        Matcher m = USE_INSTEAD.matcher(t);
        if (m.find()) {
            BankDirectory.Bank b = dir.resolve(m.group(1));
            if (b != null) return b;
        }
        m = SWITCH.matcher(t);
        if (m.find()) return dir.resolve(m.group(1));
        return null;
    }
}
