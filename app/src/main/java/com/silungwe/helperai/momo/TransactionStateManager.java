package com.silungwe.helperai.momo;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Transaction state machine. The safety rule lives here: AWAITING_USER_PIN can only be entered from
 * VERIFYING_RECIPIENT, and only after the recipient, amount and network have all been verified.
 * Pure Java so the rule is unit-tested.
 */
public final class TransactionStateManager {

    public enum State {
        IDLE, IDENTIFYING_RECIPIENT, RESOLVING_NETWORK, REQUESTING_AMOUNT, STARTING_USSD,
        NAVIGATING_MENU, ENTERING_RECIPIENT, ENTERING_AMOUNT, VERIFYING_RECIPIENT,
        AWAITING_USER_PIN, COMPLETED, FAILED, CANCELLED
    }

    private static final Map<State, Set<State>> NEXT = new EnumMap<State, Set<State>>(State.class);

    private static void allow(State from, State... to) {
        Set<State> s = NEXT.get(from);
        if (s == null) {
            s = EnumSet.noneOf(State.class);
            NEXT.put(from, s);
        }
        for (State t : to) s.add(t);
    }

    static {
        allow(State.IDLE, State.IDENTIFYING_RECIPIENT);
        allow(State.IDENTIFYING_RECIPIENT, State.RESOLVING_NETWORK);
        allow(State.RESOLVING_NETWORK, State.REQUESTING_AMOUNT);
        allow(State.REQUESTING_AMOUNT, State.STARTING_USSD);
        allow(State.STARTING_USSD, State.NAVIGATING_MENU);
        allow(State.NAVIGATING_MENU, State.ENTERING_RECIPIENT);
        allow(State.ENTERING_RECIPIENT, State.ENTERING_AMOUNT);
        allow(State.ENTERING_AMOUNT, State.VERIFYING_RECIPIENT);
        allow(State.VERIFYING_RECIPIENT, State.AWAITING_USER_PIN);
        allow(State.AWAITING_USER_PIN, State.COMPLETED);
        // Any in-flight state may fail or be cancelled.
        for (State s : State.values()) {
            if (s != State.IDLE && s != State.COMPLETED && s != State.FAILED && s != State.CANCELLED) {
                allow(s, State.FAILED, State.CANCELLED);
            }
        }
    }

    private State state = State.IDLE;
    private boolean recipientVerified;
    private boolean amountVerified;
    private boolean networkConfirmed;
    private String lastError = "";

    public State get() {
        return state;
    }

    public String lastError() {
        return lastError;
    }

    public boolean isTerminal() {
        return state == State.COMPLETED || state == State.FAILED || state == State.CANCELLED;
    }

    public boolean isActive() {
        return state != State.IDLE && !isTerminal();
    }

    public void markRecipientVerified() { recipientVerified = true; }
    public void markAmountVerified() { amountVerified = true; }
    public void markNetworkConfirmed() { networkConfirmed = true; }

    public boolean canAuthorize() {
        return recipientVerified && amountVerified && networkConfirmed;
    }

    /** Moves to {@code to}. Returns false (and stays put) when the move is not allowed. */
    public boolean transition(State to) {
        if (to == state) return true;
        Set<State> allowed = NEXT.get(state);
        if (allowed == null || !allowed.contains(to)) {
            lastError = "Illegal transition " + state + " -> " + to;
            return false;
        }
        if (to == State.AWAITING_USER_PIN && !canAuthorize()) {
            lastError = "PIN stage refused: recipient, amount and network are not all verified";
            return false;
        }
        state = to;
        return true;
    }

    /** Back to IDLE for the next transaction; clears every verification flag. */
    public void reset() {
        state = State.IDLE;
        recipientVerified = false;
        amountVerified = false;
        networkConfirmed = false;
        lastError = "";
    }
}
