package com.silungwe.helperai.momo;

/** Maps SIM operator codes (MCC+MNC) and carrier names to a Zambian mobile money network. Pure Java. */
public final class OperatorClassifier {
    private OperatorClassifier() {}

    /**
     * Zambia is MCC 645: MNC 01 Airtel, 02 MTN, 03 Zamtel. The carrier name is only consulted when no
     * MCC/MNC is available; a SIM from another country is never treated as a Zambian provider.
     */
    public static MobileNetwork classify(String mccMnc, String carrierName) {
        String code = mccMnc == null ? "" : mccMnc.replaceAll("[^0-9]", "");
        if (code.length() >= 5) {
            if (!code.startsWith("645")) return MobileNetwork.UNKNOWN;
            String mnc = code.substring(3);
            if (mnc.equals("01")) return MobileNetwork.AIRTEL;
            if (mnc.equals("02")) return MobileNetwork.MTN;
            if (mnc.equals("03")) return MobileNetwork.ZAMTEL;
            return MobileNetwork.UNKNOWN;
        }
        MobileNetwork byName = MobileNetwork.fromText(carrierName);
        return byName;
    }
}
