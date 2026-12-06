package com.silungwe.helperai.voice;

import android.content.Context;

import java.util.HashSet;
import java.util.Set;

/**
 * Facade over the recognition engines. Order: Vosk (if the offline pack is installed), then the
 * Android on-device recognizer (API 31+), then the default online SpeechRecognizer. An engine that
 * reports UNAVAILABLE at start-up is skipped until resetEngines() is called. Main thread only.
 */
public class VoiceRecognitionManager {

    public enum ErrorType { UNAVAILABLE, PERMISSION, NETWORK, NO_SPEECH, NO_MATCH, BUSY, OTHER }

    public interface Listener {
        void onListeningStarted();
        void onVolumeChanged(float level);      // 0..1
        void onPartialResult(String text);
        void onFinalResult(String text);
        void onError(ErrorType type);
    }

    private final RecognitionEngine vosk;
    private final RecognitionEngine onDevice;
    private final RecognitionEngine online;
    private final Set<RecognitionEngine> broken = new HashSet<>();
    private RecognitionEngine active;
    private Listener listener;
    private boolean listening;

    public VoiceRecognitionManager(Context context) {
        Context app = context.getApplicationContext();
        vosk = new VoskRecognitionEngine(app);
        onDevice = new SystemRecognitionEngine(app, true);
        online = new SystemRecognitionEngine(app, false);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    private RecognitionEngine pick() {
        RecognitionEngine[] order = {vosk, onDevice, online};
        for (RecognitionEngine e : order) {
            if (!broken.contains(e) && e.isAvailable()) return e;
        }
        return null;
    }

    public boolean isAvailable() {
        return pick() != null;
    }

    public boolean isListening() {
        return listening;
    }

    /** Which engine would be used right now, for the Voice check. */
    public String describeEngine() {
        RecognitionEngine e = pick();
        return "Speech input: " + (e == null ? "none available" : e.name());
    }

    /** Call after the offline pack was installed or removed. */
    public void resetEngines() {
        broken.clear();
    }

    public void startListening() {
        if (listening) return;
        begin(pick());
    }

    private void begin(RecognitionEngine engine) {
        if (engine == null) {
            if (listener != null) listener.onError(ErrorType.UNAVAILABLE);
            return;
        }
        active = engine;
        listening = true;
        engine.start(callback);
    }

    /** Ask the engine to finish; a final result (or error) is still delivered. */
    public void stopListening() {
        if (listening && active != null) active.stop();
    }

    /** Abort silently: no callbacks are delivered afterwards. */
    public void cancel() {
        listening = false;
        if (active != null) active.cancel();
    }

    public void destroy() {
        listening = false;
        vosk.destroy();
        onDevice.destroy();
        online.destroy();
        listener = null;
    }

    private final RecognitionEngine.Callback callback = new RecognitionEngine.Callback() {
        @Override
        public void onReady() {
            if (listening && listener != null) listener.onListeningStarted();
        }

        @Override
        public void onVolume(float level) {
            if (listening && listener != null) listener.onVolumeChanged(level);
        }

        @Override
        public void onPartial(String text) {
            if (listening && listener != null) listener.onPartialResult(text);
        }

        @Override
        public void onFinal(String text) {
            if (!listening) return;
            listening = false;
            if (listener != null) listener.onFinalResult(text);
        }

        @Override
        public void onError(ErrorType type) {
            if (!listening) return;
            if (type == ErrorType.UNAVAILABLE && active != null) {
                broken.add(active);
                RecognitionEngine next = pick();
                if (next != null) {
                    begin(next);
                    return;
                }
            }
            listening = false;
            if (listener != null) listener.onError(type);
        }
    };
}
