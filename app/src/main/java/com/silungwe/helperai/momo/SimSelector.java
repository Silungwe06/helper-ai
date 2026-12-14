package com.silungwe.helperai.momo;

import java.util.List;
import java.util.Set;

/**
 * Decides which SIM to pay from when the phone has several mobile money SIMs and the user did not
 * explicitly say which one. The recipient's network and the source SIM are independent: a network
 * mentioned loosely ("send 200 to 0966733314 on Airtel") is only a soft hint for the SIM.
 * Pure Java.
 */
public final class SimSelector {
    private SimSelector() {}

    /**
     * @param sims        networks of the candidate SIMs, in slot order
     * @param soft        loosely mentioned network, or UNKNOWN
     * @param implemented networks whose provider can actually run a transaction
     * @return index into {@code sims}, or -1 when the user genuinely has to be asked
     */
    public static int pickAmongSeveral(List<MobileNetwork> sims, MobileNetwork soft,
                                       Set<MobileNetwork> implemented) {
        if (soft != null && soft.isKnown() && implemented.contains(soft)) {
            int hit = -1;
            for (int i = 0; i < sims.size(); i++) {
                if (sims.get(i) == soft) {
                    if (hit >= 0) return -1; // two SIMs on the same network: ask which one
                    hit = i;
                }
            }
            if (hit >= 0) return hit;
        }
        int only = -1;
        for (int i = 0; i < sims.size(); i++) {
            if (implemented.contains(sims.get(i))) {
                if (only >= 0) return -1;     // more than one usable SIM: ask
                only = i;
            }
        }
        return only;
    }
}
