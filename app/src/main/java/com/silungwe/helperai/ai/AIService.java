package com.silungwe.helperai.ai;

import com.silungwe.helperai.conversation.Message;

import java.util.List;

/**
 * Abstraction over any external AI backend. Implementations may invoke the callback
 * from a background thread; callers must marshal to the main thread.
 */
public interface AIService {

    interface Callback {
        void onSuccess(String reply);
        void onError(AIException error);
    }

    /** True when the backend has everything it needs (e.g. an API key) to answer. */
    boolean isConfigured();

    /** Generate a reply for the conversation. The last message is the newest user message. */
    void generateReply(List<Message> history, Callback callback);

    /** Abort any in-flight request. The callback of an aborted request is not invoked. */
    void cancel();
}
