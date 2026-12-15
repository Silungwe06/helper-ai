package com.silungwe.helperai.momo;

/**
 * One mobile money service. Providers do not share menu layouts, so each is its own module and
 * decides, screen by screen, what to select or type next.
 */
public interface MobileMoneyProvider {
    MobileNetwork network();

    /** USSD service code, e.g. "*115#". */
    String dialCode();

    /** False for modules that are only architectural placeholders. */
    boolean isImplemented();

    /** True when the menu path depends on the recipient's network (Airtel: own vs other networks). */
    boolean needsRecipientNetwork();

    /** True when this module can walk to the balance PIN prompt. */
    default boolean supportsBalance() { return false; }

    /** Next action for the balance check. At the PIN prompt it returns HALT: the user types the PIN. */
    default UssdAction decideBalance(FlowContext ctx, UssdScreen screen) {
        return UssdAction.fail("Balance check isn't built for this network yet.");
    }

    /** True when this module can cash out at an agent. */
    default boolean supportsWithdraw() { return false; }

    /** Next action for an agent cash-out. At the PIN prompt it returns HALT: the user types the PIN. */
    default UssdAction decideWithdraw(FlowContext ctx, UssdScreen screen) {
        return UssdAction.fail("Cash out at an agent isn't built for this network yet.");
    }

    /** True when this module can walk a bank transfer up to the PIN prompt. */
    default boolean supportsBank() { return false; }

    /** Next action for a bank transfer. The final summary is checked by the manager; the PIN is the user's. */
    default UssdAction decideBank(FlowContext ctx, UssdScreen screen) {
        return UssdAction.fail("Bank transfers aren't built for this network yet.");
    }

    /** Decides the next action for {@code screen}, advancing {@code ctx}. Never sees the PIN. */
    UssdAction decide(FlowContext ctx, UssdScreen screen);
}
