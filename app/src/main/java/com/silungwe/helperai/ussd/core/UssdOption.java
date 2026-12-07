package com.silungwe.helperai.ussd.core;

/** One numbered choice in a USSD menu. */
public final class UssdOption {
    public final int number;
    public final String label;
    /** True when choosing it could start or confirm a financial/account operation (never auto-explored). */
    public final boolean sensitive;
    /** True for Back / Home / Next / Exit style entries (never explored). */
    public final boolean navigation;

    public UssdOption(int number, String label, boolean sensitive, boolean navigation) {
        this.number = number;
        this.label = label;
        this.sensitive = sensitive;
        this.navigation = navigation;
    }

    public String key() {
        return UssdChangeDetector.normalize(label);
    }

    @Override
    public String toString() {
        return number + ". " + label;
    }
}
