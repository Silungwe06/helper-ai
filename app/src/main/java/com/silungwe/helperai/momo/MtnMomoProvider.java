package com.silungwe.helperai.momo;

/** MTN MoMo Zambia placeholder. The USSD code is the commonly published one and is unverified. */
public final class MtnMomoProvider implements MobileMoneyProvider {
    @Override public MobileNetwork network() { return MobileNetwork.MTN; }
    @Override public String dialCode() { return "*303#"; }
    @Override public boolean isImplemented() { return false; }
    @Override public boolean needsRecipientNetwork() { return false; }

    @Override
    public UssdAction decide(FlowContext ctx, UssdScreen screen) {
        return UssdAction.fail("MTN MoMo is not implemented yet.");
    }
}
