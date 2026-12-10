package com.silungwe.helperai.assistant;

import java.util.Locale;

/** Pure helpers that keep trivial control words away from the chat model. */
public final class AssistantGuards {
    private AssistantGuards() { }

    /**
     * Reply for a bare "cancel" / "stop" / "never mind" or a lone option number when nothing is waiting for it
     * (the money and USSD flows already had their chance). Null for anything else.
     */
    public static String bareControlReply(String input) {
        if (input == null) return null;
        String t = input.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
        if (t.matches("(cancel|stop|never mind|nevermind|forget it|abort|cancel that|stop that)")) {
            return "Okay. Nothing is in progress right now.";
        }
        if (t.matches("\\d{1,2}")) {
            return "I'm not waiting for an option number right now. Ask first, for example \"show me the data packages\".";
        }
        return null;
    }
}
