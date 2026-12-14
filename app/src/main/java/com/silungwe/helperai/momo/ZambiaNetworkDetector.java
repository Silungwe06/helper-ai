package com.silungwe.helperai.momo;

import java.util.HashMap;
import java.util.Map;

/**
 * Normalises Zambian mobile numbers and predicts their network.
 *
 * A prefix is only a PREDICTION: mobile number portability means the current network can differ.
 * Priority (highest first): explicit user statement, verified record of a specific number
 * (e.g. from a live USSD lookup), prefix prediction, unknown. A prefix never overrides what the
 * user said. Pure Java.
 */
public final class ZambiaNetworkDetector {

    public enum Verification { USER_EXPLICIT, VERIFIED_SOURCE, PREFIX_PREDICTION, UNKNOWN }

    public static final class Result {
        public final String number;
        public final String normalizedNumber;      // +260XXXXXXXXX or null
        public final MobileNetwork predictedNetwork;
        public final NumberPrefixTable.Confidence confidence;
        public final Verification verification;
        public final String operatorLabel;         // e.g. "Beeline" even when not a supported network
        /** True when the user named a network that differs from what the prefix suggests. */
        public final boolean prefixDisagrees;

        Result(String number, String normalized, MobileNetwork net, NumberPrefixTable.Confidence conf,
               Verification v, String operatorLabel, boolean disagrees) {
            this.number = number;
            this.normalizedNumber = normalized;
            this.predictedNetwork = net;
            this.confidence = conf;
            this.verification = v;
            this.operatorLabel = operatorLabel;
            this.prefixDisagrees = disagrees;
        }

        public String toJson() {
            return "{\"number\":" + q(number) + ",\"normalized_number\":" + q(normalizedNumber)
                    + ",\"predicted_network\":" + q(predictedNetwork.name())
                    + ",\"confidence\":" + q(confidence.name())
                    + ",\"verification_status\":" + q(verification.name()) + "}";
        }

        private static String q(String s) {
            return s == null ? "null" : "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        }
    }

    private static final ZambiaNetworkDetector DEFAULT = new ZambiaNetworkDetector(NumberPrefixTable.defaults());

    public static ZambiaNetworkDetector defaultInstance() {
        return DEFAULT;
    }

    private final NumberPrefixTable table;
    /** Numbers whose current network was confirmed by a trustworthy source (portability-aware). */
    private final Map<String, MobileNetwork> verified = new HashMap<String, MobileNetwork>();

    public ZambiaNetworkDetector(NumberPrefixTable table) {
        this.table = table;
    }

    public NumberPrefixTable table() {
        return table;
    }

    /** Returns +260XXXXXXXXX for a plausible Zambian mobile number in any common format, else null. */
    public static String normalize(String raw) {
        if (raw == null) return null;
        String d = raw.replaceAll("[^0-9]", "");
        if (d.startsWith("00260")) d = d.substring(2);
        String national;
        if (d.length() == 12 && d.startsWith("260")) national = d.substring(3);
        else if (d.length() == 10 && d.charAt(0) == '0') national = d.substring(1);
        else if (d.length() == 9) national = d;
        else return null;
        char c = national.charAt(0);
        if (c != '5' && c != '7' && c != '9') return null; // geographic (2xx) and others are not mobile
        return "+260" + national;
    }

    /** Records that a specific number is currently on this network (e.g. confirmed live). */
    public void recordVerifiedNetwork(String raw, MobileNetwork network) {
        String n = normalize(raw);
        if (n != null && network != null && network.isKnown()) verified.put(n, network);
    }

    /** Prediction from verified records and the prefix table only. */
    public Result detect(String raw) {
        String n = normalize(raw);
        if (n == null) {
            return new Result(raw, null, MobileNetwork.UNKNOWN, NumberPrefixTable.Confidence.NONE,
                    Verification.UNKNOWN, null, false);
        }
        MobileNetwork v = verified.get(n);
        if (v != null) {
            return new Result(raw, n, v, NumberPrefixTable.Confidence.HIGH,
                    Verification.VERIFIED_SOURCE, v.shortName, false);
        }
        NumberPrefixTable.Entry e = table.lookup(n.substring(4));
        if (e == null) {
            return new Result(raw, n, MobileNetwork.UNKNOWN, NumberPrefixTable.Confidence.NONE,
                    Verification.UNKNOWN, null, false);
        }
        if (!e.network.isKnown()) {
            return new Result(raw, n, MobileNetwork.UNKNOWN, NumberPrefixTable.Confidence.NONE,
                    Verification.UNKNOWN, e.operatorLabel, false);
        }
        return new Result(raw, n, e.network, e.confidence, Verification.PREFIX_PREDICTION,
                e.operatorLabel, false);
    }

    /** Full priority chain: an explicit network always wins over verified data and prefixes. */
    public Result resolve(String raw, MobileNetwork explicit) {
        Result base = detect(raw);
        if (explicit == null || !explicit.isKnown()) return base;
        boolean disagrees = base.predictedNetwork.isKnown() && base.predictedNetwork != explicit;
        return new Result(raw, base.normalizedNumber, explicit, NumberPrefixTable.Confidence.HIGH,
                Verification.USER_EXPLICIT, explicit.shortName, disagrees);
    }
}
