package com.silungwe.helperai.ai;

/** Failure from an AI backend, carrying a message that is safe to show/speak to the user. */
public class AIException extends Exception {
    public enum Type { NOT_CONFIGURED, NO_NETWORK, TIMEOUT, AUTH, RATE_LIMIT, SERVER, MODEL_NOT_FOUND, BAD_RESPONSE, CANCELLED, UNKNOWN }

    private final Type type;

    public AIException(Type type, String userMessage) {
        super(userMessage);
        this.type = type;
    }

    public AIException(Type type, String userMessage, Throwable cause) {
        super(userMessage, cause);
        this.type = type;
    }

    public Type getType() { return type; }
    public String getUserMessage() { return getMessage(); }
}
