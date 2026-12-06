package com.silungwe.helperai.assistant;

import android.content.Intent;

/** What the assistant wants to show, say and do in reply to a user request. */
public final class AssistantResponse {
    public final String text;
    public final boolean isError;
    public final boolean clearConversation;
    /** Optional action to run once the reply has been spoken (e.g. launching an app). */
    public final Intent followUpIntent;
    /** Runtime permissions the UI should request now (null when none). */
    public final String[] permissionsNeeded;
    /** What to speak when it differs from the text shown (null = speak {@link #text}). */
    public final String spokenText;

    private AssistantResponse(String text, boolean isError, boolean clearConversation, Intent followUpIntent,
                              String[] permissionsNeeded, String spokenText) {
        this.text = text;
        this.isError = isError;
        this.clearConversation = clearConversation;
        this.followUpIntent = followUpIntent;
        this.permissionsNeeded = permissionsNeeded;
        this.spokenText = spokenText;
    }

    public static AssistantResponse reply(String text) {
        return new AssistantResponse(text, false, false, null, null, null);
    }

    public static AssistantResponse error(String text) {
        return new AssistantResponse(text, true, false, null, null, null);
    }

    public static AssistantResponse launch(String text, Intent intent) {
        return new AssistantResponse(text, false, false, intent, null, null);
    }

    public static AssistantResponse clear(String text) {
        return new AssistantResponse(text, false, true, null, null, null);
    }

    /** A reply that also asks the UI to request runtime permissions. */
    public static AssistantResponse needPermissions(String text, String[] permissions) {
        return new AssistantResponse(text, false, false, null, permissions, null);
    }

    /** Same reply, but speak {@code spoken} instead of the displayed text. */
    public AssistantResponse withSpoken(String spoken) {
        return new AssistantResponse(text, isError, clearConversation, followUpIntent, permissionsNeeded, spoken);
    }
}
