package com.silungwe.helperai.momo;

import java.math.BigDecimal;

/** Mutable progress of one USSD run, owned by the manager and advanced by the provider module. */
public final class FlowContext {
    public enum Phase { START, SEND_TARGET, NETWORK_PICK, RECIPIENT_ENTRY, NUMBER, AMOUNT, VERIFY, BAL_MENU, BAL_PIN, W_MENU, W_AGENT, W_AMOUNT, W_AFTER }

    public final String recipientNumber;
    public final BigDecimal amount;
    /** Network the recipient is on. Must be a confirmed value, never a bare prefix guess. */
    public final MobileNetwork recipientNetwork;

    public Phase phase = Phase.START;
    /** Cash-out only: the agent code the user gave and the agent name Airtel showed. */
    public String agentCode;
    public String agentName;
    public boolean numberTyped;
    /** Other Networks route: the intermediate "Mobile Account" screen has been passed. */
    public boolean mobileAccountPicked;
    public boolean amountTyped;

    public FlowContext(String recipientNumber, BigDecimal amount, MobileNetwork recipientNetwork) {
        this.recipientNumber = recipientNumber;
        this.amount = amount;
        this.recipientNetwork = recipientNetwork;
    }
}
