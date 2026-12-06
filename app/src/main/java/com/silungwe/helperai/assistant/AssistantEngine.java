package com.silungwe.helperai.assistant;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.silungwe.helperai.ai.AIException;
import com.silungwe.helperai.ai.AIService;
import com.silungwe.helperai.conversation.Message;

import java.util.List;

/**
 * Decides how to answer a user request: first on-device commands, then the external AI.
 * Responses are always delivered on the main thread.
 */
public class AssistantEngine {

    public interface Callback {
        void onResponse(AssistantResponse response);
    }

    private static final String NOT_CONFIGURED_TEXT =
            "I can handle basic commands like the time, your battery and opening apps. "
                    + "To chat about anything else, add your AI API key in Settings.";

    private final CommandProcessor commands;
    private final AIService aiService;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private int requestToken;

    public AssistantEngine(Context context, AIService aiService) {
        this.commands = new CommandProcessor(context);
        this.aiService = aiService;
    }

    public boolean isAiConfigured() {
        return aiService.isConfigured();
    }

    /** Process the newest user message. {@code history} must already include it as the last item. */
    public void process(String input, List<Message> history, final Callback callback) {
        final int token = ++requestToken;

        final AssistantResponse local = commands.tryHandle(input);
        if (local != null) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (token == requestToken) callback.onResponse(local);
                }
            });
            return;
        }

        if (!aiService.isConfigured()) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (token == requestToken) {
                        callback.onResponse(AssistantResponse.reply(NOT_CONFIGURED_TEXT));
                    }
                }
            });
            return;
        }

        aiService.generateReply(history, new AIService.Callback() {
            @Override
            public void onSuccess(final String reply) {
                deliver(token, callback, AssistantResponse.reply(reply));
            }

            @Override
            public void onError(final AIException error) {
                deliver(token, callback, AssistantResponse.error(error.getUserMessage()));
            }
        });
    }

    private void deliver(final int token, final Callback callback, final AssistantResponse response) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (token == requestToken) callback.onResponse(response);
            }
        });
    }

    /** Drop any pending request; its callback will not fire. */
    public void cancel() {
        requestToken++;
        aiService.cancel();
    }
}
