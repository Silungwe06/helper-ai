package com.silungwe.helperai.momo;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Checks what the provider's own screen says against what the user asked for, and builds the
 * "TRANSACTION READY" card and spoken prompt. Pure Java.
 */
public final class TransactionConfirmationManager {

    public enum Result { OK, AMOUNT_NOT_SHOWN, AMOUNT_MISMATCH, NUMBER_MISMATCH, NAME_NOT_SHOWN, NAME_MISMATCH }

    public static final class Outcome {
        public final Result result;
        /** Recipient name exactly as the provider displayed it (null if none). */
        public final String providerName;

        Outcome(Result result, String providerName) {
            this.result = result;
            this.providerName = providerName;
        }

        public boolean ok() {
            return result == Result.OK;
        }
    }

    /**
     * @param expectedName   contact name the user meant (null when they gave a bare number, in
     *                       which case the provider's name is shown for the user to review)
     * @param expectedNumber normalised number we typed
     * @param expectedAmount amount we typed
     * @param screenText     the provider's response text (never contains the PIN)
     */
    public Outcome verify(String expectedName, String expectedNumber, BigDecimal expectedAmount,
                          String screenText) {
        String providerName = UssdScreenParser.extractRecipientName(screenText);

        boolean amountShown = false;
        List<BigDecimal> amounts = UssdScreenParser.extractAmounts(screenText);
        if (amounts.isEmpty()) return new Outcome(Result.AMOUNT_NOT_SHOWN, providerName);
        for (BigDecimal a : amounts) {
            if (a.compareTo(expectedAmount) == 0) { amountShown = true; break; }
        }
        if (!amountShown) return new Outcome(Result.AMOUNT_MISMATCH, providerName);

        List<String> numbers = UssdScreenParser.extractNumbers(screenText);
        if (!numbers.isEmpty()) {
            boolean match = false;
            for (String n : numbers) {
                if (PhoneNumbers.sameNumber(n, expectedNumber)) { match = true; break; }
            }
            if (!match) return new Outcome(Result.NUMBER_MISMATCH, providerName);
        }

        if (providerName == null) return new Outcome(Result.NAME_NOT_SHOWN, null);
        if (expectedName != null && !nameMatches(expectedName, providerName)) {
            return new Outcome(Result.NAME_MISMATCH, providerName);
        }
        return new Outcome(Result.OK, providerName);
    }

    /**
     * True when the provider's name plausibly refers to the expected person. Every expected token
     * (up to two) must appear in the provider's name, so "Sharon Banda" never matches "SHARON NALUNGWE".
     */
    public static boolean nameMatches(String expected, String provider) {
        List<String> e = tokens(expected);
        List<String> p = tokens(provider);
        if (e.isEmpty() || p.isEmpty()) return false;
        int overlap = 0;
        for (String t : e) if (p.contains(t)) overlap++;
        return overlap >= Math.min(2, e.size());
    }

    private static List<String> tokens(String s) {
        List<String> out = new ArrayList<String>();
        if (s == null) return out;
        for (String w : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z ]", " ").split(" ")) {
            if (w.length() >= 2) out.add(w);
        }
        return out;
    }

    public static String formatKwacha(BigDecimal amount) {
        return "K" + amount.stripTrailingZeros().toPlainString();
    }

    public static String spokenKwacha(BigDecimal amount) {
        return amount.stripTrailingZeros().toPlainString() + " kwacha";
    }

    public String buildReadyCard(String recipient, String number, MobileNetwork network, BigDecimal amount) {
        return "TRANSACTION READY\n\n"
                + "Recipient: " + recipient + "\n"
                + "Number: " + number + "\n"
                + "Network: " + network.serviceName + "\n"
                + "Amount: " + formatKwacha(amount) + "\n\n"
                + "ACTION REQUIRED:\n"
                + "Enter your mobile money PIN to authorize.";
    }

    public String buildSpokenPrompt(String recipient, MobileNetwork network, BigDecimal amount) {
        return "Please confirm the recipient and amount. This is " + spokenKwacha(amount) + " to "
                + recipient + " on " + network.serviceName + ". Your PIN is required to complete this "
                + "transaction. Enter it yourself on the " + network.shortName + " screen. "
                + "If this is not right, cancel and do not enter your PIN.";
    }

    public String explain(Result r, String providerName, String expectedName, BigDecimal amount) {
        switch (r) {
            case AMOUNT_NOT_SHOWN:
                return "The " + "provider's screen didn't show an amount, so I can't confirm it.";
            case AMOUNT_MISMATCH:
                return "The amount on the provider's screen is not " + spokenKwacha(amount) + ".";
            case NUMBER_MISMATCH:
                return "The number on the provider's screen is not the one I entered.";
            case NAME_NOT_SHOWN:
                return "I couldn't read a recipient name from the provider's screen, so I can't confirm who gets the money.";
            case NAME_MISMATCH:
                return "The provider shows the recipient as " + providerName + ", but you asked for "
                        + expectedName + ".";
            default:
                return "";
        }
    }
}
