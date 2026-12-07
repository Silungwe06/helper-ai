package com.silungwe.helperai.voice;

import java.util.ArrayList;
import java.util.List;

/**
 * Holds the recognizer's other guesses for the most recent final result, so a misheard name
 * ("Port Chanda") can still be matched to a contact through a later guess ("Paul Chanda").
 * Main thread only.
 */
public final class RecognitionAlternatives {
    private RecognitionAlternatives() {}

    private static List<String> last = new ArrayList<String>();

    public static void set(List<String> guesses) {
        last = guesses == null ? new ArrayList<String>() : new ArrayList<String>(guesses);
    }

    /** The other guesses (best-first, excluding {@code transcript}); empty unless they belong to it. */
    public static List<String> othersFor(String transcript) {
        List<String> out = new ArrayList<String>();
        if (transcript == null || last.isEmpty() || !last.get(0).trim().equalsIgnoreCase(transcript.trim())) {
            return out;
        }
        for (int i = 1; i < last.size(); i++) out.add(last.get(i));
        return out;
    }
}
