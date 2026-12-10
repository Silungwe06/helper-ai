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
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * AIService for any OpenAI-compatible chat-completions endpoint (Groq, Gemini, OpenRouter,
 * OpenAI, ...). Streams the reply (SSE) and automatically tries backup models when one fails.
 * Endpoints, models and keys come from AssistantSettings; nothing is hardcoded.
 */
public class OpenAiCompatibleService implements AIService {

    private static final int MAX_TOKENS = 300;
    private static final int MAX_ATTEMPTS = 3;
    private static final int CONNECT_TIMEOUT_MS = 10000;
    private static final int READ_TIMEOUT_MS = 20000;

    /** One model on one provider. */
    private static final class Target {
        final String providerName;
        final String endpoint;
        final String apiKey;
        final String model;

        Target(String providerName, String endpoint, String apiKey, String model) {
            this.providerName = providerName;
            this.endpoint = endpoint;
            this.apiKey = apiKey;
            this.model = model;
        }

        String label() {
            return providerName + " \u00b7 " + model;
        }
    }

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
        return !buildChain().isEmpty();
    }

    @Override
    public void streamReply(final List<Message> history, final StreamCallback callback) {
        final int myGeneration = generation.incrementAndGet();
        final List<Target> chain = buildChain();

        if (chain.isEmpty()) {
            callback.onError(new AIException(AIException.Type.NOT_CONFIGURED,
                    "AI is not set up yet. Add a free API key in Settings."));
            return;
        }
        if (!NetworkUtils.isOnline(context)) {
            callback.onError(new AIException(AIException.Type.NO_NETWORK,
                    "I can't reach the internet right now."));
            return;
        }

        String profile = settings.getUserProfile();
        final String system = settings.getSystemPrompt()
                + (profile.isEmpty() ? "" : " What the user wants you to remember about them: " + profile)
                + " You cannot dial USSD codes, read phone menus, select options, buy bundles or move money yourself; "
                + "the app does that with its own tools. Never claim you selected or bought anything, and never invent USSD "
                + "menus, packages or prices. If the user seems to want a USSD action, say you couldn't carry it out and ask "
                + "them to say, for example, \"show me the data packages\" or an option number."
                + " Current date and time on the device: "
                + DateFormat.getDateTimeInstance().format(new Date()) + ".";

        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    runChain(myGeneration, chain, system, history, callback);
                } catch (Throwable t) {
                    com.silungwe.helperai.util.CrashLogger.record(context, "AI request", t);
                    if (generation.get() == myGeneration) {
                        callback.onError(new AIException(AIException.Type.UNKNOWN,
                                "Something went wrong while contacting the AI service."));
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

    // ------------------------------------------------------------ fallback chain

    /** Active provider's first two models, then the first model of every other provider with a key. */
    private List<Target> buildChain() {
        List<Target> chain = new ArrayList<>();
        String active = settings.getProviderId();
        List<Target> activeTargets = targetsFor(active);
        List<Target> others = new ArrayList<>();
        for (ProviderPresets.Preset p : ProviderPresets.all()) {
            if (p.id.equals(active)) continue;
            List<Target> ts = targetsFor(p.id);
            if (!ts.isEmpty()) others.add(ts.get(0));
        }
        for (int i = 0; i < activeTargets.size() && chain.size() < 2; i++) {
            chain.add(activeTargets.get(i));
        }
        for (Target t : others) {
            if (chain.size() < MAX_ATTEMPTS) chain.add(t);
        }
        for (int i = 2; i < activeTargets.size() && chain.size() < MAX_ATTEMPTS; i++) {
            chain.add(activeTargets.get(i));
        }
        return chain;
    }

    private List<Target> targetsFor(String providerId) {
        List<Target> out = new ArrayList<>();
        String key = settings.getApiKey(providerId).trim();
        String endpoint = settings.getEndpoint(providerId).trim();
        if (key.isEmpty() || !endpoint.startsWith("https://")) return out;
        String name = ProviderPresets.find(providerId).name;
        int paren = name.indexOf(" (");
        if (paren > 0) name = name.substring(0, paren);
        for (String model : ProviderPresets.splitModels(settings.getModels(providerId))) {
            out.add(new Target(name, endpoint, key, model));
        }
        return out;
    }

    private void runChain(int myGeneration, List<Target> chain, String system,
                          List<Message> history, StreamCallback callback) {
        AIException first = null;
        int attempts = 0;
        for (int i = 0; i < chain.size(); i++) {
            if (generation.get() != myGeneration) return;
            Target target = chain.get(i);
            StringBuilder reply = new StringBuilder();
            attempts++;
            try {
                requestOnce(target, system, history, myGeneration, reply, callback);
                if (generation.get() != myGeneration) return;
                String full = reply.toString().trim();
                if (full.isEmpty()) {
                    throw new AIException(AIException.Type.BAD_RESPONSE,
                            "The AI service returned an empty answer.");
                }
                callback.onComplete(full, target.label());
                return;
            } catch (AIException e) {
                if (generation.get() != myGeneration || e.getType() == AIException.Type.CANCELLED) return;
                if (reply.length() > 0) {
                    // Part of the answer was already shown and spoken: keep it instead of starting over.
                    callback.onComplete(reply.toString().trim(), target.label());
                    return;
                }
                if (first == null) first = e;
                if (e.getType() == AIException.Type.NO_NETWORK) break;
                if (i + 1 < chain.size()) {
                    try {
                        Thread.sleep(300L * (i + 1));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }
        if (generation.get() != myGeneration) return;
        if (first == null) {
            first = new AIException(AIException.Type.UNKNOWN,
                    "Something went wrong while contacting the AI service.");
        }
        String message = first.getUserMessage();
        if (attempts > 1 && first.getType() != AIException.Type.NO_NETWORK) {
            message = message + " I also tried " + (attempts - 1)
                    + (attempts - 1 == 1 ? " backup model." : " backup models.");
        }
        callback.onError(new AIException(first.getType(), message));
    }

    // ------------------------------------------------------------ one request

    private void requestOnce(Target target, String system, List<Message> history, int myGeneration,
                             StringBuilder reply, StreamCallback callback) throws AIException {
        HttpURLConnection conn = null;
        try {
            JSONArray messages = new JSONArray();
            messages.put(new JSONObject().put("role", "system").put("content", system));
            for (Message m : history) {
                if (m.getText() == null || m.getText().trim().isEmpty()) continue;
                String role = m.getRole() == Message.Role.USER ? "user" : "assistant";
                messages.put(new JSONObject().put("role", role).put("content", m.getText()));
            }
            JSONObject body = new JSONObject()
                    .put("model", target.model)
                    .put("messages", messages)
                    .put("max_tokens", MAX_TOKENS)
                    .put("stream", true);

            conn = (HttpURLConnection) new URL(target.endpoint).openConnection();
            activeConnection = conn;
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "text/event-stream, application/json");
            conn.setRequestProperty("Authorization", "Bearer " + target.apiKey);

            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw mapHttpError(code, readAll(conn.getErrorStream()), target);
            }

            String contentType = conn.getContentType();
            if (contentType != null && contentType.toLowerCase(Locale.US).contains("text/event-stream")) {
                readStream(conn.getInputStream(), myGeneration, reply, callback);
            } else {
                // The provider ignored "stream": deliver the whole answer as one piece.
                String text = parseReply(readAll(conn.getInputStream()));
                if (generation.get() != myGeneration) {
                    throw new AIException(AIException.Type.CANCELLED, "Cancelled");
                }
                reply.append(text);
                callback.onDelta(text);
            }
        } catch (AIException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new AIException(AIException.Type.TIMEOUT,
                    "The AI service took too long to respond.", e);
        } catch (IOException e) {
            throw new AIException(AIException.Type.NO_NETWORK,
                    "I couldn't reach the AI service. Check your connection.", e);
        } catch (Exception e) {
            throw new AIException(AIException.Type.UNKNOWN,
                    "Something went wrong while contacting the AI service.", e);
        } finally {
            activeConnection = null;
            if (conn != null) conn.disconnect();
        }
    }

    private void readStream(InputStream in, int myGeneration, StringBuilder reply,
                            StreamCallback callback) throws IOException, AIException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (generation.get() != myGeneration) {
                    throw new AIException(AIException.Type.CANCELLED, "Cancelled");
                }
                line = line.trim();
                if (!line.startsWith("data:")) continue;
                String data = line.substring(5).trim();
                if (data.isEmpty()) continue;
                if (data.equals("[DONE]")) break;
                String delta = extractDelta(data);
                if (delta != null && !delta.isEmpty()) {
                    reply.append(delta);
                    callback.onDelta(delta);
                }
            }
        }
    }

    private static String extractDelta(String data) throws AIException {
        JSONObject root;
        try {
            root = new JSONObject(data);
        } catch (Exception e) {
            return null; // ignore a malformed chunk
        }
        if (root.optJSONObject("error") != null) {
            throw new AIException(AIException.Type.SERVER,
                    "The AI service stopped with an error.");
        }
        JSONArray choices = root.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return null;
        JSONObject first = choices.optJSONObject(0);
        if (first == null) return null;
        JSONObject delta = first.optJSONObject("delta");
        if (delta == null) return null;
        Object content = delta.opt("content");
        return (content instanceof String) ? (String) content : null;
    }

    private static String parseReply(String json) throws AIException {
        try {
            JSONObject root = new JSONObject(json);
            JSONArray choices = root.getJSONArray("choices");
            String content = choices.getJSONObject(0).getJSONObject("message").getString("content");
            content = content.trim();
            if (content.isEmpty()) {
                throw new AIException(AIException.Type.BAD_RESPONSE,
                        "The AI service returned an empty answer.");
            }
            return content;
        } catch (AIException e) {
            throw e;
        } catch (Exception e) {
            throw new AIException(AIException.Type.BAD_RESPONSE,
                    "I got an unexpected response from the AI service.", e);
        }
    }

    private static AIException mapHttpError(int code, String body, Target target) {
        String detail = "";
        try {
            detail = new JSONObject(body).getJSONObject("error").optString("message", "");
        } catch (Exception ignored) {
        }
        String lower = detail.toLowerCase(Locale.US);
        if (code == 401 || code == 403) {
            return new AIException(AIException.Type.AUTH,
                    "The " + target.providerName + " key was rejected. Please check it in Settings.");
        }
        if (code == 404 || (code == 400 && lower.contains("model")
                && (lower.contains("not found") || lower.contains("does not exist")
                || lower.contains("decommissioned") || lower.contains("not supported")))) {
            return new AIException(AIException.Type.MODEL_NOT_FOUND,
                    "The model " + target.model + " isn't available on " + target.providerName
                            + " any more. Change the model name in Settings.");
        }
        if (code == 429) {
            return new AIException(AIException.Type.RATE_LIMIT,
                    "The free limit for " + target.providerName + " was reached or it is busy.");
        }
        if (code >= 500) {
            return new AIException(AIException.Type.SERVER,
                    target.providerName + " is having problems right now.");
        }
        if (detail.length() > 120) detail = detail.substring(0, 120);
        return new AIException(AIException.Type.UNKNOWN,
                "The AI service returned an error (" + code + ")." + (detail.isEmpty() ? "" : " " + detail));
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
