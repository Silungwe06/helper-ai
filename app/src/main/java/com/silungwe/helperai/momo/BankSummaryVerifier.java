package com.silungwe.helperai.momo;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads Airtel's bank-transfer summary screen and checks it against what the user asked for.
 * Reference layout (an observation, not a guarantee):
 * <pre>
 *   Pay ZMW 50 to Zanaco
 *   No: 4590800100181
 *   ELISHA SILUNGWE
 *   Charges ZMW 2.5
 *   Terms and Conditions Apply.
 *   Enter PIN to confirm.
 * </pre>
 * The bank, account number and amount must all match; the account holder's name must be present
 * so the user can see who gets the money. The fee is read when shown. Pure Java; no PIN is ever
 * involved.
 */
public final class BankSummaryVerifier {
    private BankSummaryVerifier() {}

    public enum Result { OK, AMOUNT_NOT_SHOWN, AMOUNT_MISMATCH, BANK_MISMATCH, ACCOUNT_NOT_SHOWN,
        ACCOUNT_MISMATCH, NAME_NOT_SHOWN }

    public static final class Outcome {
        public final Result result;
        public final String bankLabel;      // as shown by Airtel
        public final String accountShown;   // digits as shown
        public final String holderName;     // as shown, null if absent
        public final BigDecimal fee;        // null when the screen shows none

        Outcome(Result result, String bankLabel, String accountShown, String holderName, BigDecimal fee) {
            this.result = result;
            this.bankLabel = bankLabel;
            this.accountShown = accountShown;
            this.holderName = holderName;
            this.fee = fee;
        }

        public boolean ok() {
            return result == Result.OK;
        }
    }

    private static final Pattern PAY = Pattern.compile(
            "(?is)\\bpay\\s+(?:zmw|zk|k)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s+to\\s+"
                    + "(.+?)(?=\\s+(?:no|acc(?:ount)?)\\s*[:.#-]|\\s+charges?\\b|[\\r\\n]|$)");
    private static final Pattern ACCOUNT = Pattern.compile(
            "(?i)\\b(?:no|acc(?:ount)?(?:\\s*(?:no|number))?)\\s*[:.#-]\\s*(\\d[\\d -]{3,24}\\d)");
    private static final Pattern NAME = Pattern.compile(
            "(?is)(?:no|acc(?:ount)?(?:\\s*(?:no|number))?)\\s*[:.#-]\\s*\\d[\\d -]{3,24}\\d\\s*[\\r\\n ]+"
                    + "([A-Za-z][A-Za-z .'\\-]{1,60}?)(?=\\s*(?:[\\r\\n]|charges?\\b|fees?\\b|terms\\b|enter\\b|$))");
    private static final Pattern FEE = Pattern.compile(
            "(?i)\\b(?:charges?|fees?)\\s*(?:are|is|of)?\\s*[:\\-]?\\s*(?:zmw|zk|k)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)");
    private static final Pattern NOT_A_NAME = Pattern.compile("(?i)^(charges?|fees?|terms|enter|pin|confirm)\\b.*");

    public static Outcome verify(BankDirectory dir, BankDirectory.Bank expectedBank, String expectedAccount,
                                 BigDecimal expectedAmount, String text) {
        String t = text == null ? "" : text;
        Matcher pay = PAY.matcher(t);
        if (!pay.find()) return new Outcome(Result.AMOUNT_NOT_SHOWN, null, null, null, null);
        BigDecimal shown = new BigDecimal(pay.group(1).replace(",", ""));
        String label = pay.group(2).trim().replaceAll("[.:]+$", "").trim();

        String account = null;
        Matcher a = ACCOUNT.matcher(t);
        if (a.find()) account = a.group(1).replaceAll("[^0-9]", "");

        String name = null;
        Matcher n = NAME.matcher(t);
        if (n.find()) {
            String cand = n.group(1).trim();
            if (!NOT_A_NAME.matcher(cand).matches()) name = cand;
        }

        BigDecimal fee = null;
        Matcher f = FEE.matcher(t);
        if (f.find()) fee = new BigDecimal(f.group(1).replace(",", ""));

        if (shown.compareTo(expectedAmount) != 0) return new Outcome(Result.AMOUNT_MISMATCH, label, account, name, fee);
        if (!dir.labelMatches(expectedBank, label)) return new Outcome(Result.BANK_MISMATCH, label, account, name, fee);
        if (account == null) return new Outcome(Result.ACCOUNT_NOT_SHOWN, label, null, name, fee);
        if (!account.equals(expectedAccount)) return new Outcome(Result.ACCOUNT_MISMATCH, label, account, name, fee);
        if (name == null) return new Outcome(Result.NAME_NOT_SHOWN, label, account, null, fee);
        return new Outcome(Result.OK, label, account, name, fee);
    }

    public static String explain(Outcome o, BankDirectory.Bank bank, String account, BigDecimal amount) {
        switch (o.result) {
            case AMOUNT_NOT_SHOWN:
                return "Airtel's summary screen didn't show the payment line, so I can't confirm the details.";
            case AMOUNT_MISMATCH:
                return "The amount on Airtel's screen is not " + TransactionConfirmationManager.spokenKwacha(amount) + ".";
            case BANK_MISMATCH:
                return "Airtel shows the bank as " + o.bankLabel + ", but you asked for " + bank.displayName + ".";
            case ACCOUNT_NOT_SHOWN:
                return "Airtel's screen didn't show the account number, so I can't confirm it.";
            case ACCOUNT_MISMATCH:
                return "The account number on Airtel's screen is not the one you gave me.";
            case NAME_NOT_SHOWN:
                return "I couldn't read the account holder's name on Airtel's screen, so I can't confirm who gets the money.";
            default:
                return "";
        }
    }

    public static String card(Outcome o, String bankName, BigDecimal amount) {
        return "TRANSACTION READY\n\n"
                + "Bank: " + bankName + "\n"
                + "Account: " + o.accountShown + "\n"
                + "Account holder: " + o.holderName + "\n"
                + "Amount: " + TransactionConfirmationManager.formatKwacha(amount) + "\n"
                + "Fee: " + (o.fee == null ? "not shown on the screen" : TransactionConfirmationManager.formatKwacha(o.fee))
                + "\n\nACTION REQUIRED:\nCheck these details, then enter your Airtel Money PIN yourself to authorize.";
    }

    public static String spoken(Outcome o, String bankName, BigDecimal amount) {
        String digits = o.accountShown.replaceAll("(\\d)", "$1 ").trim();
        return "Please check these details. Bank: " + bankName + ". Account number: " + digits
                + ". Account holder: " + o.holderName + ". Amount: "
                + TransactionConfirmationManager.spokenKwacha(amount) + ". "
                + (o.fee == null ? "I couldn't see a fee on the screen, so check it yourself. "
                : "Fee: " + TransactionConfirmationManager.spokenKwacha(o.fee) + ". ")
                + "If everything is right, enter your Airtel Money PIN yourself on the screen. "
                + "If anything looks wrong, say cancel and do not enter your PIN.";
    }
}
