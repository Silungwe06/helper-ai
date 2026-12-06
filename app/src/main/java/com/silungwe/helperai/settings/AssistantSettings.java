package com.silungwe.helperai.settings;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * User-configurable settings. The API key is entered by the user at runtime and is
 * never compiled into the app. Stored in app-private storage (backups are disabled).
 */
public class AssistantSettings {
    public static final String DEFAULT_ENDPOINT = "https://api.openai.com/v1/chat/completions";
    public static final String DEFAULT_MODEL = "gpt-4o-mini";

    private static final String PREFS = "helper_ai_settings";
    private static final String KEY_API_KEY = "api_key";
    private static final String KEY_ENDPOINT = "endpoint";
    private static final String KEY_MODEL = "model";
    private static final String KEY_VOICE = "voice_enabled";
    private static final String KEY_HANDS_FREE = "hands_free";

    private final SharedPreferences prefs;

    public AssistantSettings(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public String getApiKey() { return prefs.getString(KEY_API_KEY, ""); }
    public String getEndpoint() { return prefs.getString(KEY_ENDPOINT, DEFAULT_ENDPOINT); }
    public String getModel() { return prefs.getString(KEY_MODEL, DEFAULT_MODEL); }
    public boolean isVoiceEnabled() { return prefs.getBoolean(KEY_VOICE, true); }
    public boolean isHandsFree() { return prefs.getBoolean(KEY_HANDS_FREE, false); }
    public boolean isAiConfigured() { return !getApiKey().trim().isEmpty(); }

    public void save(String apiKey, String endpoint, String model) {
        prefs.edit()
                .putString(KEY_API_KEY, apiKey)
                .putString(KEY_ENDPOINT, endpoint)
                .putString(KEY_MODEL, model)
                .apply();
    }

    public void setHandsFree(boolean enabled) {
        prefs.edit().putBoolean(KEY_HANDS_FREE, enabled).apply();
    }

    public void setVoiceEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_VOICE, enabled).apply();
    }
}
