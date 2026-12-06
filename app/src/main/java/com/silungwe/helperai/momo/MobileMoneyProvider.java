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

    /** Decides the next action for {@code screen}, advancing {@code ctx}. Never sees the PIN. */
    UssdAction decide(FlowContext ctx, UssdScreen screen);
}
