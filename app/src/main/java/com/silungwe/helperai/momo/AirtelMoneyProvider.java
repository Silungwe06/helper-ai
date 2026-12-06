package com.silungwe.helperai.momo;

import java.util.Locale;

/**
 * Airtel Money Zambia (*115#).
 *
 * Reference flow (from screenshots, NOT guaranteed current): Main menu "Send Money" -> "Airtel
 * Customers" / "Other networks" -> "Enter Number" -> mobile number -> amount -> provider shows the
 * recipient's name and a confirmation. Menu options are matched by LABEL, never by a hard-coded digit,
 * because the numbering can change. If the expected label is missing the run fails safely.
 */
public final class AirtelMoneyProvider implements MobileMoneyProvider {

    @Override public MobileNetwork network() { return MobileNetwork.AIRTEL; }
    @Override public String dialCode() { return "*115#"; }
    @Override public boolean isImplemented() { return true; }
    @Override public boolean needsRecipientNetwork() { return true; }

    @Override
    public UssdAction decide(FlowContext ctx, UssdScreen s) {
        // A PIN prompt is only acceptable once the amount has been typed (VERIFY phase).
        if (s.kind == UssdScreen.Kind.PIN_PROMPT && ctx.phase != FlowContext.Phase.VERIFY) {
            return UssdAction.fail("Airtel asked for a PIN earlier than expected, so I stopped. "
                    + "Do not enter your PIN on that screen.");
        }
        if (s.kind == UssdScreen.Kind.ERROR) {
            return UssdAction.fail("Airtel replied with a problem: " + shorten(s.text));
        }

        switch (ctx.phase) {
            case START: {
                UssdScreen.Option o = s.find("send money");
                if (o == null) o = s.find("send");
                if (o == null) return unexpected("the Airtel main menu didn't show Send Money", s);
                ctx.phase = FlowContext.Phase.SEND_TARGET;
                return UssdAction.send(String.valueOf(o.number), UssdAction.Step.MENU);
            }
            case SEND_TARGET: {
                boolean own = ctx.recipientNetwork == MobileNetwork.AIRTEL;
                UssdScreen.Option o = own ? s.find("airtel") : s.find("other", "network");
                if (o == null) return unexpected("the Send Money menu didn't show the expected option", s);
                ctx.phase = own ? FlowContext.Phase.RECIPIENT_ENTRY : FlowContext.Phase.NETWORK_PICK;
                return UssdAction.send(String.valueOf(o.number), UssdAction.Step.MENU);
            }
            case NETWORK_PICK: {
                String key = ctx.recipientNetwork.shortName.toLowerCase(Locale.ROOT);
                UssdScreen.Option o = s.find(key);
                if (o == null) return unexpected("the other-networks menu didn't list " + ctx.recipientNetwork.shortName, s);
                ctx.phase = FlowContext.Phase.RECIPIENT_ENTRY;
                return UssdAction.send(String.valueOf(o.number), UssdAction.Step.MENU);
            }
            case RECIPIENT_ENTRY: {
                if (s.kind == UssdScreen.Kind.PROMPT_NUMBER) return typeNumber(ctx);
                UssdScreen.Option o = s.find("enter", "number");
                if (o == null) o = s.find("enter");
                if (o == null) return unexpected("the recipient menu didn't show Enter Number", s);
                ctx.phase = FlowContext.Phase.NUMBER;
                return UssdAction.send(String.valueOf(o.number), UssdAction.Step.MENU);
            }
            case NUMBER:
                if (s.kind != UssdScreen.Kind.PROMPT_NUMBER) return unexpected("expected the mobile number prompt", s);
                return typeNumber(ctx);
            case AMOUNT:
                if (s.kind != UssdScreen.Kind.PROMPT_AMOUNT) return unexpected("expected the amount prompt", s);
                if (ctx.amountTyped) return UssdAction.fail("The amount prompt appeared twice. I did not retype it.");
                ctx.amountTyped = true;
                ctx.phase = FlowContext.Phase.VERIFY;
                return UssdAction.send(ctx.amount.stripTrailingZeros().toPlainString(), UssdAction.Step.AMOUNT);
            case VERIFY:
                return UssdAction.verify();
            default:
                return UssdAction.fail("Unknown flow state.");
        }
    }

    // ------------------------------------------------------------------ balance
    // Reference path (from screenshots): main menu "Account/PIN" -> "Check Balance" -> "Please Enter PIN".

    @Override public boolean supportsBalance() { return true; }

    @Override
    public UssdAction decideBalance(FlowContext ctx, UssdScreen s) {
        if (s.kind == UssdScreen.Kind.PIN_PROMPT) {
            if (ctx.phase == FlowContext.Phase.BAL_PIN) return UssdAction.halt();
            return UssdAction.fail("Airtel asked for a PIN earlier than expected, so I stopped. "
                    + "Do not enter your PIN on that screen.");
        }
        if (s.kind == UssdScreen.Kind.ERROR) {
            return UssdAction.fail("Airtel replied with a problem: " + shorten(s.text));
        }
        switch (ctx.phase) {
            case START: {
                UssdScreen.Option o = s.find("account");
                if (o == null) return unexpected("the Airtel main menu didn't show Account/PIN", s);
                ctx.phase = FlowContext.Phase.BAL_MENU;
                return UssdAction.send(String.valueOf(o.number), UssdAction.Step.MENU);
            }
            case BAL_MENU: {
                UssdScreen.Option o = s.find("check", "balance");
                if (o == null) o = s.find("balance");
                if (o == null) return unexpected("the Account menu didn't show Check Balance", s);
                ctx.phase = FlowContext.Phase.BAL_PIN;
                return UssdAction.send(String.valueOf(o.number), UssdAction.Step.MENU);
            }
            default:
                return unexpected("expected the PIN prompt after Check Balance", s);
        }
    }

    private static UssdAction typeNumber(FlowContext ctx) {
        if (ctx.numberTyped) return UssdAction.fail("The number prompt appeared twice. I did not retype it.");
        ctx.numberTyped = true;
        ctx.phase = FlowContext.Phase.AMOUNT;
        return UssdAction.send(ctx.recipientNumber, UssdAction.Step.RECIPIENT);
    }

    private static UssdAction unexpected(String what, UssdScreen s) {
        return UssdAction.fail("Unexpected Airtel screen: " + what + ". I stopped without sending anything. "
                + "Screen said: " + shorten(s.text));
    }

    private static String shorten(String t) {
        String one = t.replaceAll("\\s+", " ").trim();
        return one.length() > 160 ? one.substring(0, 160) + "..." : one;
    }
}
