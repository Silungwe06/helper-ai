package com.silungwe.helperai.momo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Configurable table of Zambian mobile number prefixes (NDC, written WITHOUT the leading 0).
 * Pure Java. Nothing else in the app hard-codes prefixes: change this table (or load overrides
 * with {@link #applyOverrides(String)}) and every consumer follows.
 *
 * Every default row records where it comes from. HIGH = listed in the ZICTA/ITU national
 * numbering plan or the Wikipedia summary of it. MEDIUM = reported (ITU communication of
 * 24 Dec 2024, via secondary sources) but not confirmed against the primary document.
 */
public final class NumberPrefixTable {

    public enum Confidence { HIGH, MEDIUM, NONE }

    public static final class Entry {
        public final String prefix;
        public final MobileNetwork network;
        public final String operatorLabel;
        public final Confidence confidence;
        public final String source;

        public Entry(String prefix, MobileNetwork network, String operatorLabel,
                     Confidence confidence, String source) {
            this.prefix = prefix;
            this.network = network;
            this.operatorLabel = operatorLabel;
            this.confidence = confidence;
            this.source = source;
        }
    }

    private final Map<String, Entry> entries = new LinkedHashMap<String, Entry>();

    public static NumberPrefixTable defaults() {
        NumberPrefixTable t = new NumberPrefixTable();
        String itu = "ZICTA national numbering plan (ITU OB, 28.IX.2022) / Wikipedia";
        t.put(new Entry("95", MobileNetwork.ZAMTEL, "Zamtel", Confidence.HIGH, itu));
        t.put(new Entry("75", MobileNetwork.ZAMTEL, "Zamtel", Confidence.HIGH, itu));
        t.put(new Entry("96", MobileNetwork.MTN, "MTN", Confidence.HIGH, itu));
        t.put(new Entry("76", MobileNetwork.MTN, "MTN", Confidence.HIGH, itu));
        t.put(new Entry("97", MobileNetwork.AIRTEL, "Airtel", Confidence.HIGH, itu));
        t.put(new Entry("77", MobileNetwork.AIRTEL, "Airtel", Confidence.HIGH, itu));
        // Beeline is a real operator but not a supported mobile money network here.
        t.put(new Entry("98", MobileNetwork.UNKNOWN, "Beeline", Confidence.HIGH, itu));
        String newer = "Reported new ranges (ITU communication 24.XII.2024, secondary sources) - unconfirmed";
        t.put(new Entry("55", MobileNetwork.ZAMTEL, "Zamtel", Confidence.MEDIUM, newer));
        t.put(new Entry("56", MobileNetwork.MTN, "MTN", Confidence.MEDIUM, newer));
        t.put(new Entry("57", MobileNetwork.AIRTEL, "Airtel", Confidence.MEDIUM, newer));
        return t;
    }

    public void put(Entry e) {
        entries.put(e.prefix, e);
    }

    /** @param nationalNumber the 9-digit national significant number, e.g. "966733314". */
    public Entry lookup(String nationalNumber) {
        if (nationalNumber == null || nationalNumber.length() < 2) return null;
        return entries.get(nationalNumber.substring(0, 2));
    }

    public List<Entry> all() {
        return new ArrayList<Entry>(entries.values());
    }

    /**
     * Applies override lines of the form {@code prefix,NETWORK,CONFIDENCE,source}
     * (e.g. {@code 58,AIRTEL,MEDIUM,ITU bulletin}). Blank lines and lines starting with # are
     * ignored; malformed lines are skipped. Returns how many rows were applied.
     */
    public int applyOverrides(String text) {
        if (text == null) return 0;
        int applied = 0;
        for (String line : text.split("\n")) {
            String l = line.trim();
            if (l.isEmpty() || l.startsWith("#")) continue;
            String[] p = l.split(",", 4);
            if (p.length < 3) continue;
            String prefix = p[0].trim();
            if (!prefix.matches("[0-9]{2}")) continue;
            MobileNetwork net;
            Confidence conf;
            try {
                net = MobileNetwork.valueOf(p[1].trim().toUpperCase(Locale.ROOT));
                conf = Confidence.valueOf(p[2].trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                continue;
            }
            put(new Entry(prefix, net, net.shortName, conf, p.length > 3 ? p[3].trim() : "user override"));
            applied++;
        }
        return applied;
    }
}
