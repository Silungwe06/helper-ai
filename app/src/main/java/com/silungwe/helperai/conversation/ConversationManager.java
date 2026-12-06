package com.silungwe.helperai.conversation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Holds the conversation history. Main-thread only. */
public class ConversationManager {

    public interface Listener {
        void onMessageAdded(int index);
        void onMessageChanged(int index);
        void onCleared();
    }

    private final List<Message> messages = new ArrayList<>();
    private Listener listener;

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public Message add(Message.Role role, String text) {
        Message message = new Message(role, text);
        messages.add(message);
        if (listener != null) listener.onMessageAdded(messages.size() - 1);
        return message;
    }

    /** Call after changing a message's text or label (streaming). */
    public void notifyChanged(Message message) {
        int index = messages.lastIndexOf(message);
        if (index >= 0 && listener != null) listener.onMessageChanged(index);
    }

    public void clear() {
        messages.clear();
        if (listener != null) listener.onCleared();
    }

    public int size() {
        return messages.size();
    }

    public List<Message> getMessages() {
        return Collections.unmodifiableList(messages);
    }

    /** Snapshot of the last N user/assistant messages (errors excluded) for the AI model. */
    public List<Message> recentForModel(int maxMessages) {
        List<Message> result = new ArrayList<>();
        for (int i = messages.size() - 1; i >= 0 && result.size() < maxMessages; i--) {
            Message m = messages.get(i);
            if (m.getRole() != Message.Role.ERROR && !m.isSensitive() && !m.getText().trim().isEmpty()) result.add(0, m);
        }
        return result;
    }
}
