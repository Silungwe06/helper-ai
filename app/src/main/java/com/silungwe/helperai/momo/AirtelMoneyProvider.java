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

        // A transient screen such as "Airtel Message Redirecting..." has nothing to read or press: wait for the real one.
        if (ctx.phase != FlowContext.Phase.VERIFY && isInterim(s)) return UssdAction.waitForScreen();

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
                if (o == null && !ctx.mobileAccountPicked) {
                    // Other Networks -> Mobile Account -> (list of operators). Read it, don't assume it.
                    UssdScreen.Option acct = s.find("mobile", "account");
                    if (acct != null) {
                        ctx.mobileAccountPicked = true;
                        return UssdAction.send(String.valueOf(acct.number), UssdAction.Step.MENU);
                    }
                }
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

    /** A "please wait" style screen: no menu, no input, nothing to read. Wait for the real one. */
    private static boolean isInterim(UssdScreen s) {
        return s.kind == UssdScreen.Kind.INFO && s.options.isEmpty() && !s.hasInput;
    }


    // ------------------------------------------------------------------ bank transfer
    // Reference path (NOT guaranteed current): Send Money -> Banks -> Transfer to Bank -> <bank from the live list,
    // "n" = next page> -> Enter Account Number -> Enter Amount -> summary -> PIN. Every option is matched by LABEL
    // on the live screen; the bank's option number is never assumed.

    @Override public boolean supportsBank() { return true; }

    @Override
    public UssdAction decideBank(FlowContext ctx, UssdScreen s) {
        if (s.kind == UssdScreen.Kind.PIN_PROMPT && ctx.phase != FlowContext.Phase.VERIFY) {
            return UssdAction.fail("Airtel asked for a PIN earlier than expected, so I stopped. "
                    + "Do not enter your PIN on that screen.");
        }
        if (s.kind == UssdScreen.Kind.ERROR) {
            return UssdAction.fail("Airtel replied with a problem: " + shorten(s.text));
        }
        if (ctx.phase != FlowContext.Phase.VERIFY && isInterim(s)) return UssdAction.waitForScreen();
        String lower = s.text.toLowerCase(Locale.ROOT);

        switch (ctx.phase) {
            case START: {
                UssdScreen.Option o = s.find("send money");
                if (o == null) o = s.find("send");
                if (o == null) return unexpected("the Airtel main menu didn't show Send Money", s);
                ctx.phase = FlowContext.Phase.B_BANKS;
                return UssdAction.send(String.valueOf(o.number), UssdAction.Step.MENU);
            }
            case B_BANKS: {
                UssdScreen.Option o = s.find("banks");
                if (o == null) o = s.find("bank");
                if (o == null) return unexpected("the Send Money menu didn't show Banks", s);
                ctx.phase = FlowContext.Phase.B_TRANSFER;
                return UssdAction.send(String.valueOf(o.number), UssdAction.Step.MENU);
            }
            case B_TRANSFER: {
                UssdScreen.Option o = s.find("transfer", "bank");
                if (o == null) return unexpected("the Banks menu didn't show Transfer to Bank", s);
                ctx.phase = FlowContext.Phase.B_PICK;
                return UssdAction.send(String.valueOf(o.number), UssdAction.Step.MENU);
            }
            case B_PICK: {
                if (ctx.bank == null || ctx.bankDirectory == null) {
                    return UssdAction.fail("I lost track of which bank you wanted, so I stopped. Nothing was sent.");
                }
                UssdScreen.Option o = BankMenuMatcher.findOption(s, ctx.bank, ctx.bankDirectory);
                if (o != null) {
                    ctx.phase = FlowContext.Phase.B_ACCOUNT;
                    return UssdAction.send(String.valueOf(o.number), UssdAction.Step.MENU);
                }
                if (s.options.isEmpty()) return unexpected("expected the list of banks", s);
                if (BankMenuMatcher.hasNextPage(s) && ctx.bankPages < 4) {
                    ctx.bankPages++;
                    return UssdAction.send("n", UssdAction.Step.MENU);
                }
                return UssdAction.fail(ctx.bank.displayName + " isn't on Airtel's bank list, so I stopped. "
                        + "Nothing was sent.");
            }
            case B_ACCOUNT: {
                if (!s.hasInput || !s.options.isEmpty() || !lower.contains("account")) {
                    return unexpected("expected the account number prompt", s);
                }
                if (ctx.numberTyped) return UssdAction.fail("The account number prompt appeared twice. I did not retype it.");
                ctx.numberTyped = true;
                ctx.phase = FlowContext.Phase.B_AMOUNT;
                return UssdAction.send(ctx.recipientNumber, UssdAction.Step.RECIPIENT);
            }
            case B_AMOUNT: {
                if (!s.hasInput || !lower.contains("amount")) return unexpected("expected the amount prompt", s);
                if (ctx.amountTyped) return UssdAction.fail("The amount prompt appeared twice. I did not retype it.");
                ctx.amountTyped = true;
                ctx.phase = FlowContext.Phase.VERIFY;
                return UssdAction.send(ctx.amount.stripTrailingZeros().toPlainString(), UssdAction.Step.AMOUNT);
            }
            case VERIFY:
                return UssdAction.verify();
            default:
                return UssdAction.fail("Unknown flow state.");
        }
    }

    // ------------------------------------------------------------------ cash out at an Airtel agent
    // Reference path (from screenshots): main menu "Get Cash" -> "Airtel Agent" -> "Enter Agent Code/Number" ->
    // "You are about to withdraw from <number> <NAME> ... Enter AMOUNT" -> PIN.

    @Override public boolean supportsWithdraw() { return true; }

    @Override
    public UssdAction decideWithdraw(FlowContext ctx, UssdScreen s) {
        if (s.kind == UssdScreen.Kind.PIN_PROMPT) {
            if (ctx.phase == FlowContext.Phase.W_AFTER) return UssdAction.halt();
            return UssdAction.fail("Airtel asked for a PIN earlier than expected, so I stopped. "
                    + "Do not enter your PIN on that screen.");
        }
        String lower = s.text.toLowerCase(Locale.ROOT);
        // The real amount screen says "CASHOUT CANNOT BE REVERSED", and "cannot" looks like an error word.
        boolean amountPrompt = ctx.phase == FlowContext.Phase.W_AMOUNT && s.hasInput
                && lower.contains("enter amount") && UssdScreenParser.extractAgentName(s.text) != null;
        if (s.kind == UssdScreen.Kind.ERROR && !amountPrompt) {
            return UssdAction.fail("Airtel replied with a problem: " + shorten(s.text));
        }
        if (isInterim(s)) return UssdAction.waitForScreen();
        switch (ctx.phase) {
            case START: {
                UssdScreen.Option o = s.find("get cash");
                if (o == null) o = s.find("cash");
                if (o == null) return unexpected("the Airtel main menu didn't show Get Cash", s);
                ctx.phase = FlowContext.Phase.W_MENU;
                return UssdAction.send(String.valueOf(o.number), UssdAction.Step.MENU);
            }
            case W_MENU: {
                if (s.hasInput && s.options.isEmpty() && lower.contains("agent")) {
                    ctx.phase = FlowContext.Phase.W_AGENT; // went straight to the agent prompt
                    return decideWithdraw(ctx, s);
                }
                UssdScreen.Option o = s.find("airtel", "agent");
                if (o == null) return unexpected("the cash out menu didn't show Airtel Agent", s);
                ctx.phase = FlowContext.Phase.W_AGENT;
                return UssdAction.send(String.valueOf(o.number), UssdAction.Step.MENU);
            }
            case W_AGENT: {
                if (!s.hasInput || !lower.contains("agent")) return unexpected("expected the agent code prompt", s);
                ctx.phase = FlowContext.Phase.W_AMOUNT;
                return UssdAction.send(ctx.agentCode, UssdAction.Step.MENU);
            }
            case W_AMOUNT: {
                if (!s.hasInput || !lower.contains("amount")) return unexpected("expected the amount prompt", s);
                String name = UssdScreenParser.extractAgentName(s.text);
                String shown = UssdScreenParser.extractAgentNumber(s.text);
                if (name == null) {
                    return UssdAction.fail("I couldn't read the agent's name that Airtel showed, so I cancelled "
                            + "to be safe. Screen said: " + shorten(s.text));
                }
                if (shown != null && shown.length() >= 9 && ctx.agentCode.length() >= 9
                        && !shown.equals(ctx.agentCode)) {
                    return UssdAction.fail("Airtel shows agent number " + shown + " but you asked for "
                            + ctx.agentCode + ", so I cancelled.");
                }
                if (ctx.amountTyped) return UssdAction.fail("The amount prompt appeared twice. I did not retype it.");
                ctx.agentName = name;
                ctx.amountTyped = true;
                ctx.phase = FlowContext.Phase.W_AFTER;
                return UssdAction.send(ctx.amount.stripTrailingZeros().toPlainString(), UssdAction.Step.MENU);
            }
            case W_AFTER:
                if (s.kind == UssdScreen.Kind.CONFIRM) return UssdAction.halt();
                return unexpected("expected the PIN prompt after the amount", s);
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
        // Airtel often shows a short "please wait" screen before the PIN prompt: wait for the real one.
        if (isInterim(s)) return UssdAction.waitForScreen();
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
