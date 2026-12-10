package com.silungwe.helperai.settings;

import android.content.Context;
import android.content.SharedPreferences;

import com.silungwe.helperai.ai.ProviderPresets;

import java.util.List;

/**
 * User-configurable settings. API keys are entered by the user at runtime and are
 * never compiled into the app. Stored in app-private storage (backups are disabled).
 * Each provider keeps its own key, endpoint and model list so that backup providers
 * with a saved key can be used when the main one fails.
 */
public class AssistantSettings {
    public static final String DEFAULT_SYSTEM_PROMPT =
            "You are Helper AI, a voice assistant on an Android phone. Replies are spoken aloud: "
                    + "plain text, short, no markdown, no lists unless asked. "
                    + "The user is in Zambia; prefer Zambian kwacha (ZMW), metric units and local context when relevant. "
                    + "The user's words come from speech recognition and may contain small mistakes: silently "
                    + "correct obvious ones (names, numbers, product names) using context, and ask only when really unsure.";

    /** Always appended: the chat model must never pretend to do things only the app's own features can do. */
    public static final String CAPABILITY_RULES =
            "IMPORTANT: you are only a text chat model. You cannot run USSD codes, dial, send money, buy airtime or "
                    + "bundles, check balances, open menus or do anything on the phone. The app's own built-in features do "
                    + "that before you are asked. Never say or imply that you did, will do or cancelled such an action, and "
                    + "never invent USSD menus, codes, prices or balances. If asked to do one, say plainly that you can't "
                    + "from chat and suggest phrases like \"show me the data packages\" or \"buy ikali for K2\".";

    private static final String PREFS = "helper_ai_settings";
    // "custom" provider keeps the legacy key names so older installs keep working.
    private static final String KEY_API_KEY = "api_key";
    private static final String KEY_ENDPOINT = "endpoint";
    private static final String KEY_MODEL = "model";
    private static final String KEY_PROVIDER = "provider";
    private static final String KEY_VOICE = "voice_enabled";
    private static final String KEY_HANDS_FREE = "hands_free";
    private static final String KEY_SYSTEM_PROMPT = "system_prompt";
    private static final String KEY_USER_PROFILE = "user_profile";
    private static final int PROFILE_LIMIT = 600;

    private final SharedPreferences prefs;

    public AssistantSettings(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------ providers

    public String getProviderId() {
        String id = prefs.getString(KEY_PROVIDER, null);
        if (id != null) return id;
        // Installs from before presets existed that already saved a key stay on "custom".
        if (!prefs.getString(KEY_API_KEY, "").isEmpty()) return ProviderPresets.CUSTOM;
        return ProviderPresets.DEFAULT_ID;
    }

    public String getApiKey(String providerId) {
        return prefs.getString(ProviderPresets.CUSTOM.equals(providerId)
                ? KEY_API_KEY : KEY_API_KEY + "_" + providerId, "");
    }

    public String getEndpoint(String providerId) {
        String def = ProviderPresets.find(providerId).endpoint;
        return prefs.getString(ProviderPresets.CUSTOM.equals(providerId)
                ? KEY_ENDPOINT : KEY_ENDPOINT + "_" + providerId, def);
    }

    /** Comma separated model names, tried in order. */
    public String getModels(String providerId) {
        String def = ProviderPresets.find(providerId).models;
        return prefs.getString(ProviderPresets.CUSTOM.equals(providerId)
                ? KEY_MODEL : "models_" + providerId, def);
    }

    /** Saves the settings of one provider and makes it the active (first-tried) one. */
    public void saveProvider(String providerId, String apiKey, String endpoint, String models) {
        boolean custom = ProviderPresets.CUSTOM.equals(providerId);
        prefs.edit()
                .putString(KEY_PROVIDER, providerId)
                .putString(custom ? KEY_API_KEY : KEY_API_KEY + "_" + providerId, apiKey)
                .putString(custom ? KEY_ENDPOINT : KEY_ENDPOINT + "_" + providerId, endpoint)
                .putString(custom ? KEY_MODEL : "models_" + providerId, models)
                .apply();
    }

    /** True when at least one provider has an API key. */
    public boolean isAiConfigured() {
        for (ProviderPresets.Preset p : ProviderPresets.all()) {
            if (!getApiKey(p.id).trim().isEmpty()) return true;
        }
        return false;
    }

    /** First model of the active provider (or of the first configured one), for the status line. */
    public String getPrimaryModel() {
        String active = getProviderId();
        String model = firstModel(active);
        if (!getApiKey(active).trim().isEmpty() && !model.isEmpty()) return model;
        for (ProviderPresets.Preset p : ProviderPresets.all()) {
            if (!getApiKey(p.id).trim().isEmpty() && !firstModel(p.id).isEmpty()) return firstModel(p.id);
        }
        return model;
    }

    private String firstModel(String providerId) {
        List<String> models = ProviderPresets.splitModels(getModels(providerId));
        return models.isEmpty() ? "" : models.get(0);
    }

    // ------------------------------------------------------------ prompt

    public String getSystemPrompt() {
        String p = prefs.getString(KEY_SYSTEM_PROMPT, "");
        return (p.trim().isEmpty() ? DEFAULT_SYSTEM_PROMPT : p.trim()) + " " + CAPABILITY_RULES;
    }

    /** The text the user typed, or "" when the default prompt is in use. */
    public String getSystemPromptRaw() {
        return prefs.getString(KEY_SYSTEM_PROMPT, "");
    }

    public void setSystemPrompt(String prompt) {
        prefs.edit().putString(KEY_SYSTEM_PROMPT, prompt == null ? "" : prompt.trim()).apply();
    }

    /** "Things to remember about me": sent to the AI with every question, so it is kept short. */
    public String getUserProfile() {
        return prefs.getString(KEY_USER_PROFILE, "").trim();
    }

    public void setUserProfile(String profile) {
        String p = profile == null ? "" : profile.trim();
        if (p.length() > PROFILE_LIMIT) p = p.substring(0, PROFILE_LIMIT);
        prefs.edit().putString(KEY_USER_PROFILE, p).apply();
    }

    // ------------------------------------------------------------ voice

    public boolean isVoiceEnabled() { return prefs.getBoolean(KEY_VOICE, true); }
    public boolean isHandsFree() { return prefs.getBoolean(KEY_HANDS_FREE, false); }

    public void setHandsFree(boolean enabled) {
        prefs.edit().putBoolean(KEY_HANDS_FREE, enabled).apply();
    }

    public void setVoiceEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_VOICE, enabled).apply();
    }
}
