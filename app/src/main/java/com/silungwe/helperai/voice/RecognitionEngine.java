package com.silungwe.helperai.voice;

/** One speech-to-text backend. All callbacks are delivered on the main thread. */
public interface RecognitionEngine {

    interface Callback {
        void onReady();
        void onVolume(float level); // 0..1
        void onPartial(String text);
        void onFinal(String text);
        void onError(VoiceRecognitionManager.ErrorType type);
    }

    String name();

    boolean isAvailable();

    void start(Callback callback);

    /** Finish now; a final result (or error) is still delivered. */
    void stop();

    /** Abort silently: no callbacks afterwards. */
    void cancel();

    void destroy();
}
