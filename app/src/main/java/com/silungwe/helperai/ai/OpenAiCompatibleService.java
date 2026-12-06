package com.silungwe.helperai.ai;

import android.content.Context;

import com.silungwe.helperai.conversation.Message;
import com.silungwe.helperai.settings.AssistantSettings;
import com.silungwe.helperai.util.NetworkUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * AIService for any OpenAI-compatible chat-completions endpoint (OpenAI, OpenRouter,
 * Groq, Together, local gateways, ...). Endpoint, model and key come from AssistantSettings.
 */
public class OpenAiCompatibleService implements AIService {

    private static final String SYSTEM_PROMPT =
            "You are Helper AI, a personal voice assistant running on an Android phone. "
                    + "Your replies are spoken aloud, so answer in short, natural sentences of plain text. "
                    + "Do not use markdown, bullet lists, emojis or URLs unless the user asks for them. "
                    + "Be direct, friendly and accurate. If you are unsure, say so.";

    private final Context context;
    private final AssistantSettings settings;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicInteger generation = new AtomicInteger();
    private volatile HttpURLConnection activeConnection;

    public OpenAiCompatibleService(Context context, AssistantSettings settings) {
        this.context = context.getApplicationContext();
        this.settings = settings;
    }

    @Override
    public boolean isConfigured() {
        return settings.isAiConfigured();
    }

    @Override
    public void generateReply(final List<Message> history, final Callback callback) {
        final int myGeneration = generation.incrementAndGet();

        if (!isConfigured()) {
            callback.onError(new AIException(AIException.Type.NOT_CONFIGURED,
                    "AI is not set up yet. Add your API key in Settings."));
            return;
        }
        if (!NetworkUtils.isOnline(context)) {
            callback.onError(new AIException(AIException.Type.NO_NETWORK,
                    "I can't reach the internet right now. Check your connection and try again."));
            return;
        }

        final String endpoint = settings.getEndpoint().trim();
        final String apiKey = settings.getApiKey().trim();
        final String model = settings.getModel().trim();

        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String reply = request(endpoint, apiKey, model, history);
                    if (generation.get() == myGeneration) callback.onSuccess(reply);
                } catch (AIException e) {
                    if (generation.get() == myGeneration && e.getType() != AIException.Type.CANCELLED) {
                        callback.onError(e);
                    }
                } catch (Exception e) {
                    if (generation.get() == myGeneration) {
                        callback.onError(new AIException(AIException.Type.UNKNOWN,
                                "Something went wrong while contacting the AI service.", e));
                    }
                }
            }
        });
    }

    @Override
    public void cancel() {
        generation.incrementAndGet();
        HttpURLConnection c = activeConnection;
        if (c != null) c.disconnect();
    }

    private String request(String endpoint, String apiKey, String model, List<Message> history)
            throws AIException {
        HttpURLConnection conn = null;
        try {
            JSONArray messages = new JSONArray();
            String now = DateFormat.getDateTimeInstance().format(new Date());
            messages.put(new JSONObject().put("role", "system")
                    .put("content", SYSTEM_PROMPT + " Current date and time on the device: " + now + "."));
            for (Message m : history) {
                String role = m.getRole() == Message.Role.USER ? "user" : "assistant";
                messages.put(new JSONObject().put("role", role).put("content", m.getText()));
            }
            JSONObject body = new JSONObject().put("model", model).put("messages", messages);

            conn = (HttpURLConnection) new URL(endpoint).openConnection();
            activeConnection = conn;
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }

            int code = conn.getResponseCode();
            String response = readAll(code >= 400 ? conn.getErrorStream() : conn.getInputStream());

            if (code >= 200 && code < 300) {
                return parseReply(response);
            }
            throw mapHttpError(code, response);
        } catch (AIException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new AIException(AIException.Type.TIMEOUT,
                    "The AI service took too long to respond. Please try again.", e);
        } catch (IOException e) {
            throw new AIException(AIException.Type.NO_NETWORK,
                    "I couldn't reach the AI service. Check your connection and try again.", e);
        } catch (Exception e) {
            throw new AIException(AIException.Type.UNKNOWN,
                    "Something went wrong while contacting the AI service.", e);
        } finally {
            activeConnection = null;
            if (conn != null) conn.disconnect();
        }
    }

    private static String parseReply(String json) throws AIException {
        try {
            JSONObject root = new JSONObject(json);
            JSONArray choices = root.getJSONArray("choices");
            String content = choices.getJSONObject(0).getJSONObject("message").getString("content");
            content = content.trim();
            if (content.isEmpty()) throw new AIException(AIException.Type.BAD_RESPONSE,
                    "The AI service returned an empty answer.");
            return content;
        } catch (AIException e) {
            throw e;
        } catch (Exception e) {
            throw new AIException(AIException.Type.BAD_RESPONSE,
                    "I got an unexpected response from the AI service.", e);
        }
    }

    private static AIException mapHttpError(int code, String body) {
        String detail = "";
        try {
            detail = new JSONObject(body).getJSONObject("error").optString("message", "");
        } catch (Exception ignored) {
        }
        if (code == 401 || code == 403) {
            return new AIException(AIException.Type.AUTH,
                    "The AI service rejected my API key. Please check it in Settings.");
        }
        if (code == 429) {
            return new AIException(AIException.Type.RATE_LIMIT,
                    "The AI service is busy or your usage limit was reached. Try again shortly.");
        }
        if (code >= 500) {
            return new AIException(AIException.Type.SERVER,
                    "The AI service is having problems right now. Please try again later.");
        }
        String msg = "The AI service returned an error (" + code + ")."
                + (detail.isEmpty() ? "" : " " + detail);
        return new AIException(AIException.Type.UNKNOWN, msg);
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buf = new char[2048];
            int n;
            while ((n = reader.read(buf)) != -1) sb.append(buf, 0, n);
        }
        return sb.toString();
    }
}
