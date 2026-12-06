package com.silungwe.helperai.momo;

import java.util.Locale;

/** Zambian mobile money services supported (or planned) by Helper AI. */
public enum MobileNetwork {
    AIRTEL("Airtel Money", "Airtel"),
    MTN("MTN MoMo", "MTN"),
    ZAMTEL("Zamtel Kwacha", "Zamtel"),
    UNKNOWN("Unknown", "unknown");

    public final String serviceName;
    public final String shortName;

    MobileNetwork(String serviceName, String shortName) {
        this.serviceName = serviceName;
        this.shortName = shortName;
    }

    public boolean isKnown() {
        return this != UNKNOWN;
    }

    /** Finds a network name inside free text. "kwacha" alone is a currency, so it does not count. */
    public static MobileNetwork fromText(String text) {
        if (text == null) return UNKNOWN;
        String t = text.toLowerCase(Locale.ROOT);
        if (t.contains("airtel")) return AIRTEL;
        if (t.contains("mtn") || t.contains("momo")) return MTN;
        if (t.contains("zamtel")) return ZAMTEL;
        return UNKNOWN;
    }
}
