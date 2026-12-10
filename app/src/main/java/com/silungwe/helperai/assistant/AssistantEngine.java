package com.silungwe.helperai.assistant;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.silungwe.helperai.ai.AIException;
import com.silungwe.helperai.ai.AIService;
import com.silungwe.helperai.conversation.Message;
import com.silungwe.helperai.momo.MobileMoneyManager;

import java.util.List;

/**
 * Decides how to answer a user request: first on-device commands, then the external AI.
 * All callbacks are delivered on the main thread.
 */
public class AssistantEngine {

    public interface Callback {
        /** A complete answer (local command, setup hint or error). */
        void onResponse(AssistantResponse response);

        /** A new piece of a streaming AI reply. */
        void onStreamDelta(String delta);

        /** The streaming AI reply is complete. */
        void onStreamDone(String fullText, String modelLabel);
    }

    private static final String NOT_CONFIGURED_TEXT =
            "I can handle basic commands like the time, your battery and opening apps. "
                    + "To chat about anything else, add a free API key in Settings.";
    private static final String STILL_WORKS_HINT =
            " I can still help with the time, your battery and opening apps.";

    private final CommandProcessor commands;
    private final MobileMoneyManager money;
    private final AIService aiService;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private int requestToken;
    private final Context appContext;

    public AssistantEngine(Context context, AIService aiService) {
        this.appContext = context.getApplicationContext();
        this.commands = new CommandProcessor(context);
        this.money = MobileMoneyManager.get(context);
        this.aiService = aiService;
    }

    public boolean isAiConfigured() {
        return aiService.isConfigured();
    }

    /** Process the newest user message. {@code history} must already include it as the last item. */
    public void process(String input, List<Message> history, final Callback callback) {
        final int token = ++requestToken;

        // Money requests (and any follow-up answers during one) never reach the cloud AI.
        AssistantResponse moneyReply = null;
        try {
            moneyReply = money.tryHandle(input);
        } catch (RuntimeException e) {
            com.silungwe.helperai.util.CrashLogger.record(appContext, "mobile money", e);
        }
        if (moneyReply != null) {
            deliver(token, callback, moneyReply);
            return;
        }

        // "Show me the data packages": read the live USSD menu (read-only), answer when it arrives.
        try {
            boolean taken = com.silungwe.helperai.ussd.UssdBrowseManager.get(appContext).tryHandle(input,
                    new com.silungwe.helperai.ussd.UssdBrowseManager.Done() {
                        @Override
                        public void on(String text) {
                            deliver(token, callback, AssistantResponse.reply(text));
                        }

                        @Override
                        public void onDial(String text, String code) {
                            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_DIAL,
                                    android.net.Uri.parse("tel:" + android.net.Uri.encode(code)));
                            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                            deliver(token, callback, AssistantResponse.launch(text, i));
                        }
                    });
            if (taken) return;
        } catch (RuntimeException e) {
            com.silungwe.helperai.util.CrashLogger.record(appContext, "ussd browse", e);
        }

        final AssistantResponse local = commands.tryHandle(input);
        if (local != null) {
            deliver(token, callback, local);
            return;
        }

        String control = AssistantGuards.bareControlReply(input);
        if (control != null) {
            deliver(token, callback, AssistantResponse.reply(control));
            return;
        }

        if (!aiService.isConfigured()) {
            deliver(token, callback, AssistantResponse.reply(NOT_CONFIGURED_TEXT));
            return;
        }

        aiService.streamReply(history, new AIService.StreamCallback() {
            @Override
            public void onDelta(final String text) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token == requestToken) callback.onStreamDelta(text);
                    }
                });
            }

            @Override
            public void onComplete(final String fullText, final String modelLabel) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token == requestToken) callback.onStreamDone(fullText, modelLabel);
                    }
                });
            }

            @Override
            public void onError(AIException error) {
                String text = error.getUserMessage();
                if (error.getType() != AIException.Type.AUTH
                        && error.getType() != AIException.Type.NOT_CONFIGURED) {
                    text = text + STILL_WORKS_HINT;
                }
                deliver(token, callback, AssistantResponse.error(text));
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

    /** Drop any pending request; its callbacks will not fire. */
    public void cancel() {
        requestToken++;
        com.silungwe.helperai.ussd.UssdBrowseManager.get(appContext).cancel();
        aiService.cancel();
    }
}
