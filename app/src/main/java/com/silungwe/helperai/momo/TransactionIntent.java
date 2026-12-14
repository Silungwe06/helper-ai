package com.silungwe.helperai.momo;

import java.math.BigDecimal;

/** What the user asked for, as extracted from speech. Any field may be missing. */
public final class TransactionIntent {
    public enum Type { SEND, PAY }

    public Type type = Type.SEND;
    /** Contact name as spoken (title-cased), or null. */
    public String recipientName;
    /** Normalised local number (09XXXXXXXX), or null. */
    public String recipientNumber;
    public BigDecimal amount;
    /** Network the recipient is on, if the user said so ("someone on MTN"). */
    public MobileNetwork recipientNetwork = MobileNetwork.UNKNOWN;
    /** Network the user wants to pay FROM, if the user said so ("using Airtel"). */
    public MobileNetwork senderNetwork = MobileNetwork.UNKNOWN;
    /**
     * True when the network was named loosely ("... on Airtel") with no separate source SIM. The
     * recipient network is Airtel, and the same word is a SOFT hint for which SIM to pay from.
     */
    public boolean recipientNetworkLoose;
}
