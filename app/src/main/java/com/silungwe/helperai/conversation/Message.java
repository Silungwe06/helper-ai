package com.silungwe.helperai.conversation;

/** A single entry in the conversation. The text can grow while a reply is streaming in. */
public final class Message {
    public enum Role { USER, ASSISTANT, ERROR }

    private final Role role;
    private final long timestamp;
    private String text;
    private String modelLabel = "";
    private boolean sensitive;

    public Message(Role role, String text) {
        this.role = role;
        this.text = text;
        this.timestamp = System.currentTimeMillis();
    }

    public Role getRole() { return role; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
    public long getTimestamp() { return timestamp; }

    /** Sensitive messages (e.g. a wallet balance) are shown but never sent to the AI or saved to memory. */
    public boolean isSensitive() { return sensitive; }
    public void setSensitive(boolean sensitive) { this.sensitive = sensitive; }

    /** Which model answered, e.g. "Groq · llama-3.1-8b-instant". Empty for local answers. */
    public String getModelLabel() { return modelLabel; }
    public void setModelLabel(String label) { this.modelLabel = label == null ? "" : label; }
}
