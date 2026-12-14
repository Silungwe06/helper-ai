package com.silungwe.helperai.momo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Chooses the menu route for a transaction from (source SIM, destination type, recipient network).
 * The routes below are REFERENCE observations of Airtel Money, not guaranteed live menus: every
 * screen must still be read and checked before anything is selected, and each route says whether a
 * live driver exists. Other sources (MTN, Zamtel) get their own routes when their modules exist.
 * Pure Java.
 */
public final class TransactionRouter {
    private TransactionRouter() {}

    public enum Destination { MOBILE_MONEY, BANK, EWALLET }

    public static final class Route {
        public final boolean supported;
        public final String reason;           // why not supported, or a note
        public final List<String> steps;      // human-readable menu path (reference)
        public final boolean liveDriverBuilt; // true only when the provider can actually walk it
        public final boolean verifiedLive;    // always false: reference data, not a live observation

        Route(boolean supported, String reason, List<String> steps, boolean liveDriverBuilt) {
            this.supported = supported;
            this.reason = reason;
            this.steps = Collections.unmodifiableList(new ArrayList<String>(steps));
            this.liveDriverBuilt = liveDriverBuilt;
            this.verifiedLive = false;
        }
    }

    public static Route route(MobileNetwork source, Destination dest, MobileNetwork recipient) {
        if (source != MobileNetwork.AIRTEL) {
            String who = source == null || !source.isKnown() ? "That SIM" : source.serviceName;
            return new Route(false, who + " transfers aren't built yet; only Airtel Money has a module.",
                    Collections.<String>emptyList(), false);
        }
        switch (dest) {
            case BANK:
                return new Route(true, "Reference path; bank list and numbers must be read live (n = next page).",
                        Arrays.asList("Send Money", "Banks", "Transfer to Bank", "<bank from live list>",
                                "Account number", "Amount", "Transaction summary", "PIN (user types it)"),
                        false);
            case EWALLET:
                return new Route(true, "Reference path; the PSB list must be read live and the rest of the flow is unobserved.",
                        Arrays.asList("Send Money", "Banks", "E-Wallets", "<PSB from live list>", "Account number"),
                        false);
            default:
                if (recipient == null || !recipient.isKnown()) {
                    return new Route(false, "The recipient's network isn't known yet.",
                            Collections.<String>emptyList(), false);
                }
                if (recipient == MobileNetwork.AIRTEL) {
                    return new Route(true, "Airtel to Airtel.",
                            Arrays.asList("Send Money", "Airtel Customers", "Mobile number", "Amount",
                                    "Recipient name check", "PIN (user types it)"), true);
                }
                return new Route(true, "Airtel to another network.",
                        Arrays.asList("Send Money", "Other Networks", "Mobile Account",
                                "<" + recipient.shortName + " from live MNO list>", "Mobile number",
                                "Recipient name check", "Amount", "Transaction summary", "PIN (user types it)"), true);
        }
    }
}
