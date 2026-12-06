package com.silungwe.helperai.momo;

/** What the automation should do with the screen it just read. */
public final class UssdAction {
    public enum Type {
        /** Type {@link #value} into the dialog's input field and press Send. */
        SEND_TEXT,
        /** Recipient and amount are on screen: run verification, then stop for the PIN. */
        VERIFY,
        /** Dismiss the dialog and report {@link #reason}. */
        FAIL,
        /** Do nothing. */
        WAIT,
        /** Stop touching the dialog. The user enters the PIN. */
        HALT
    }

    /** Which part of the flow a SEND_TEXT belongs to, used to drive the state machine. */
    public enum Step { MENU, RECIPIENT, AMOUNT, NONE }

    public final Type type;
    public final String value;
    public final String reason;
    public final Step step;

    private UssdAction(Type type, String value, String reason, Step step) {
        this.type = type;
        this.value = value;
        this.reason = reason;
        this.step = step;
    }

    public static UssdAction send(String value, Step step) {
        return new UssdAction(Type.SEND_TEXT, value, null, step);
    }

    public static UssdAction verify() {
        return new UssdAction(Type.VERIFY, null, null, Step.NONE);
    }

    public static UssdAction fail(String reason) {
        return new UssdAction(Type.FAIL, null, reason, Step.NONE);
    }

    public static UssdAction waitForScreen() {
        return new UssdAction(Type.WAIT, null, null, Step.NONE);
    }

    public static UssdAction halt() {
        return new UssdAction(Type.HALT, null, null, Step.NONE);
    }
}
