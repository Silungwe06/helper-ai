package com.silungwe.helperai.momo;

import java.math.BigDecimal;

/** Mutable progress of one USSD run, owned by the manager and advanced by the provider module. */
public final class FlowContext {
    public enum Phase { START, SEND_TARGET, NETWORK_PICK, RECIPIENT_ENTRY, NUMBER, AMOUNT, VERIFY, BAL_MENU, BAL_PIN }

    public final String recipientNumber;
    public final BigDecimal amount;
    /** Network the recipient is on. Must be a confirmed value, never a bare prefix guess. */
    public final MobileNetwork recipientNetwork;

    public Phase phase = Phase.START;
    public boolean numberTyped;
    public boolean amountTyped;

    public FlowContext(String recipientNumber, BigDecimal amount, MobileNetwork recipientNetwork) {
        this.recipientNumber = recipientNumber;
        this.amount = amount;
        this.recipientNetwork = recipientNetwork;
    }
}
