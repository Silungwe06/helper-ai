package com.silungwe.helperai.ai;

import java.util.ArrayList;
import java.util.List;

/**
 * Ready-made OpenAI-compatible providers. The user only pastes an API key.
 * Free-tier availability and model IDs change often and were NOT verified against the
 * live services from the build sandbox, so every note says so and every field stays editable.
 */
public final class ProviderPresets {

    public static final String CUSTOM = "custom";
    public static final String DEFAULT_ID = "groq";

    public static final class Preset {
        public final String id;
        public final String name;
        public final String endpoint;
        /** Comma separated, tried in order. */
        public final String models;
        public final String note;

        Preset(String id, String name, String endpoint, String models, String note) {
            this.id = id;
            this.name = name;
            this.endpoint = endpoint;
            this.models = models;
            this.note = note;
        }
    }

    private static final Preset[] ALL = new Preset[]{
            new Preset("groq", "Groq (free tier)",
                    "https://api.groq.com/openai/v1/chat/completions",
                    "llama-3.1-8b-instant, llama-3.3-70b-versatile",
                    "Free key from console.groq.com. Fast. Model names unverified: edit if one is rejected."),
            new Preset("gemini", "Google Gemini (free tier)",
                    "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
                    "gemini-flash-lite-latest, gemini-flash-latest",
                    "Free key from aistudio.google.com. Endpoint checked against Google docs; free limits and model names unverified."),
            new Preset("openrouter", "OpenRouter (free models)",
                    "https://openrouter.ai/api/v1/chat/completions",
                    "openrouter/free, meta-llama/llama-3.3-70b-instruct:free",
                    "Free key from openrouter.ai. Free model names change often (unverified): look for names ending in :free."),
            new Preset(CUSTOM, "Custom (any OpenAI-compatible)",
                    "https://api.openai.com/v1/chat/completions",
                    "gpt-4o-mini",
                    "Any OpenAI-compatible chat endpoint. This is the old manual setup.")
    };

    private ProviderPresets() {}

    public static Preset[] all() {
        return ALL;
    }

    public static Preset find(String id) {
        for (Preset p : ALL) {
            if (p.id.equals(id)) return p;
        }
        return ALL[ALL.length - 1];
    }

    /** Splits "a, b ; c" into trimmed, non-empty model names. */
    public static List<String> splitModels(String csv) {
        List<String> out = new ArrayList<>();
        if (csv == null) return out;
        for (String part : csv.split("[,;\\n]")) {
            String m = part.trim();
            if (!m.isEmpty()) out.add(m);
        }
        return out;
    }
}
