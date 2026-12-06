package com.silungwe.helperai.ai;

import com.silungwe.helperai.conversation.Message;

import java.util.List;

/**
 * Abstraction over any external AI backend. Implementations may invoke the callback
 * from a background thread; callers must marshal to the main thread.
 */
public interface AIService {

    interface StreamCallback {
        /** A new piece of the reply text (may be called many times). */
        void onDelta(String text);

        /** The reply is finished. {@code fullText} is everything delivered so far, trimmed. */
        void onComplete(String fullText, String modelLabel);

        /** Nothing usable was received from any model. */
        void onError(AIException error);
    }

    /** True when the backend has everything it needs (e.g. an API key) to answer. */
    boolean isConfigured();

    /** Stream a reply for the conversation. The last message is the newest user message. */
    void streamReply(List<Message> history, StreamCallback callback);

    /** Abort any in-flight request. The callbacks of an aborted request are not invoked. */
    void cancel();
}
