package com.silungwe.helperai.voice;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Wraps Android's SpeechRecognizer. All methods must be called on the main thread and all
 * listener callbacks are delivered on the main thread. A fresh recognizer is created for
 * every session, which avoids the "recognizer busy" problems of reusing one instance.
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

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private Listener listener;
    private boolean listening;
    private float smoothedLevel;

    public VoiceRecognitionManager(Context context) {
        this.context = context.getApplicationContext();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public boolean isAvailable() {
        return SpeechRecognizer.isRecognitionAvailable(context);
    }

    public boolean isListening() {
        return listening;
    }

    public void startListening() {
        if (listening) return;
        if (!isAvailable()) {
            if (listener != null) listener.onError(ErrorType.UNAVAILABLE);
            return;
        }
        releaseNow();
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context);
        } catch (Exception e) {
            recognizer = null;
            if (listener != null) listener.onError(ErrorType.UNAVAILABLE);
            return;
        }
        recognizer.setRecognitionListener(recognitionListener);

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag());
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.getPackageName());

        smoothedLevel = 0f;
        listening = true;
        try {
            recognizer.startListening(intent);
        } catch (Exception e) {
            listening = false;
            releaseNow();
            if (listener != null) listener.onError(ErrorType.OTHER);
        }
    }

    /** Ask the recognizer to finish; a final result (or error) will still be delivered. */
    public void stopListening() {
        if (listening && recognizer != null) {
            try {
                recognizer.stopListening();
            } catch (Exception ignored) {
            }
        }
    }

    /** Abort silently: no callbacks are delivered afterwards. */
    public void cancel() {
        listening = false;
        releaseNow();
    }

    public void destroy() {
        listening = false;
        releaseNow();
        listener = null;
    }

    private void releaseNow() {
        if (recognizer != null) {
            try {
                recognizer.cancel();
            } catch (Exception ignored) {
            }
            try {
                recognizer.destroy();
            } catch (Exception ignored) {
            }
            recognizer = null;
        }
    }

    private void releaseLater() {
        final SpeechRecognizer r = recognizer;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (r == null) return;
                try {
                    r.destroy();
                } catch (Exception ignored) {
                }
                if (recognizer == r) recognizer = null;
            }
        });
    }

    private static String firstResult(Bundle bundle) {
        if (bundle == null) return "";
        ArrayList<String> list = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (list == null || list.isEmpty() || list.get(0) == null) return "";
        return list.get(0).trim();
    }

    private final RecognitionListener recognitionListener = new RecognitionListener() {
        @Override
        public void onReadyForSpeech(Bundle params) {
            if (listening && listener != null) listener.onListeningStarted();
        }

        @Override
        public void onBeginningOfSpeech() { }

        @Override
        public void onRmsChanged(float rmsdB) {
            if (!listening || listener == null) return;
            float normalized = Math.max(0f, Math.min(1f, (rmsdB + 2f) / 12f));
            smoothedLevel += (normalized - smoothedLevel) * 0.35f;
            listener.onVolumeChanged(smoothedLevel);
        }

        @Override
        public void onBufferReceived(byte[] buffer) { }

        @Override
        public void onEndOfSpeech() { }

        @Override
        public void onError(int error) {
            if (!listening) return;
            listening = false;
            releaseLater();
            if (listener == null) return;
            switch (error) {
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                    listener.onError(ErrorType.PERMISSION);
                    break;
                case SpeechRecognizer.ERROR_NETWORK:
                case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                case SpeechRecognizer.ERROR_SERVER:
                    listener.onError(ErrorType.NETWORK);
                    break;
                case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                    listener.onError(ErrorType.NO_SPEECH);
                    break;
                case SpeechRecognizer.ERROR_NO_MATCH:
                    listener.onError(ErrorType.NO_MATCH);
                    break;
                case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                case SpeechRecognizer.ERROR_TOO_MANY_REQUESTS:
                    listener.onError(ErrorType.BUSY);
                    break;
                default:
                    listener.onError(ErrorType.OTHER);
            }
        }

        @Override
        public void onResults(Bundle results) {
            if (!listening) return;
            listening = false;
            releaseLater();
            if (listener == null) return;
            String text = firstResult(results);
            if (text.isEmpty()) listener.onError(ErrorType.NO_MATCH);
            else listener.onFinalResult(text);
        }

        @Override
        public void onPartialResults(Bundle partialResults) {
            if (!listening || listener == null) return;
            String text = firstResult(partialResults);
            if (!text.isEmpty()) listener.onPartialResult(text);
        }

        @Override
        public void onEvent(int eventType, Bundle params) { }
    };
}
