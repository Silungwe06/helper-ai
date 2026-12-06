package com.silungwe.helperai.assistant;

import android.content.Intent;

/** What the assistant wants to show, say and do in reply to a user request. */
public final class AssistantResponse {
    public final String text;
    public final boolean isError;
    public final boolean clearConversation;
    /** Optional action to run once the reply has been spoken (e.g. launching an app). */
    public final Intent followUpIntent;

    private AssistantResponse(String text, boolean isError, boolean clearConversation, Intent followUpIntent) {
        this.text = text;
        this.isError = isError;
        this.clearConversation = clearConversation;
        this.followUpIntent = followUpIntent;
    }

    public static AssistantResponse reply(String text) {
        return new AssistantResponse(text, false, false, null);
    }

    public static AssistantResponse error(String text) {
        return new AssistantResponse(text, true, false, null);
    }

    public static AssistantResponse launch(String text, Intent intent) {
        return new AssistantResponse(text, false, false, intent);
    }

    public static AssistantResponse clear(String text) {
        return new AssistantResponse(text, false, true, null);
    }
}
