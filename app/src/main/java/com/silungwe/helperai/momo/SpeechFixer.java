package com.silungwe.helperai.momo;

import java.util.Locale;

/** Fixes common speech-recognition slips in money commands before they are parsed. Pure Java. */
public final class SpeechFixer {
    private SpeechFixer() {}

    public static String fix(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        s = s.replaceAll("(?i)\\bair\\s*tell?\\b", "airtel");
        s = s.replaceAll("(?i)\\bm\\.?\\s?t\\.?\\s?n\\b", "mtn");
        s = s.replaceAll("(?i)\\bzam\\s*tel\\b", "zamtel");
        s = s.replaceAll("(?i)\\b(kwatcha|quacha|kwaacha|kuacha|kwacher|quatcha|kwajah|kwaja|kwacher)\\b", "kwacha");
        s = s.replaceAll("(?i)\\b(ballance|balanse|balence|ballence|balans)\\b", "balance");
        s = s.replaceAll("(?i)\\b(with draw|withdrawal|withdraws|withdrew)\\b", "withdraw");
        s = s.replaceAll("(?i)\\bsand\\s+(?=\\d|k\\d|money)", "send ");
        s = s.replaceAll("(?i)(\\d)\\s+(too|two)\\s+(?=[a-z]{3})", "$1 to ");
        return s;
    }

    /** Lower-case, letters and digits only: used to compare spoken and stored names. */
    public static String key(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}0-9]", "");
    }
}
