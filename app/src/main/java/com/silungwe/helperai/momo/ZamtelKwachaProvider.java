package com.silungwe.helperai.momo;

/** Zamtel Kwacha placeholder. The USSD code is the commonly published one and is unverified. */
public final class ZamtelKwachaProvider implements MobileMoneyProvider {
    @Override public MobileNetwork network() { return MobileNetwork.ZAMTEL; }
    @Override public String dialCode() { return "*327#"; }
    @Override public boolean isImplemented() { return false; }
    @Override public boolean needsRecipientNetwork() { return false; }

    @Override
    public UssdAction decide(FlowContext ctx, UssdScreen screen) {
        return UssdAction.fail("Zamtel Kwacha is not implemented yet.");
    }
}
