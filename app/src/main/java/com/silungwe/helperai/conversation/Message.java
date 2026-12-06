package com.silungwe.helperai.conversation;

/** A single entry in the conversation. The text can grow while a reply is streaming in. */
public final class Message {
    public enum Role { USER, ASSISTANT, ERROR }

    private final Role role;
    private final long timestamp;
    private String text;
    private String modelLabel = "";

    public Message(Role role, String text) {
        this.role = role;
        this.text = text;
        this.timestamp = System.currentTimeMillis();
    }

    public Role getRole() { return role; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
    public long getTimestamp() { return timestamp; }

    /** Which model answered, e.g. "Groq · llama-3.1-8b-instant". Empty for local answers. */
    public String getModelLabel() { return modelLabel; }
    public void setModelLabel(String label) { this.modelLabel = label == null ? "" : label; }
}
