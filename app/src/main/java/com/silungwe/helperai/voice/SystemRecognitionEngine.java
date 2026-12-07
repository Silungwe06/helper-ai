package com.silungwe.helperai.voice;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Android's SpeechRecognizer: either the on-device recognizer (API 31+) or the default
 * (usually online, Google app) recognizer. A fresh recognizer is created per session.
 */
public class SystemRecognitionEngine implements RecognitionEngine {

    private final Context context;
    private final boolean onDevice;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private Callback callback;
    private boolean listening;
    private float smoothedLevel;

    public SystemRecognitionEngine(Context context, boolean onDevice) {
        this.context = context.getApplicationContext();
        this.onDevice = onDevice;
    }

    @Override
    public String name() {
        return onDevice ? "Android on-device recognizer" : "Android online recognizer";
    }

    @Override
    public boolean isAvailable() {
        try {
            if (onDevice) {
                return Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context);
            }
            return SpeechRecognizer.isRecognitionAvailable(context);
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void start(Callback cb) {
        releaseNow();
        callback = cb;
        try {
            if (onDevice && Build.VERSION.SDK_INT >= 31) {
                recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context);
            } else {
                recognizer = SpeechRecognizer.createSpeechRecognizer(context);
            }
        } catch (Exception e) {
            recognizer = null;
            cb.onError(VoiceRecognitionManager.ErrorType.UNAVAILABLE);
            return;
        }
        recognizer.setRecognitionListener(recognitionListener);

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag());
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.getPackageName());
        if (onDevice) intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                // Hint the recognizer toward the user's contact names (helps "Paul Chanda" over "Port Chanda").
                ArrayList<String> names = new ArrayList<String>(
                        new com.silungwe.helperai.momo.ContactResolver(context).biasNames(100));
                if (!names.isEmpty()) intent.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, names);
            } catch (RuntimeException ignored) { }
        }

        smoothedLevel = 0f;
        listening = true;
        try {
            recognizer.startListening(intent);
        } catch (Exception e) {
            listening = false;
            releaseNow();
            cb.onError(VoiceRecognitionManager.ErrorType.OTHER);
        }
    }

    @Override
    public void stop() {
        if (listening && recognizer != null) {
            try {
                recognizer.stopListening();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void cancel() {
        listening = false;
        releaseNow();
    }

    @Override
    public void destroy() {
        cancel();
        callback = null;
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
            if (listening && callback != null) callback.onReady();
        }

        @Override
        public void onBeginningOfSpeech() { }

        @Override
        public void onRmsChanged(float rmsdB) {
            if (!listening || callback == null) return;
            float normalized = Math.max(0f, Math.min(1f, (rmsdB + 2f) / 12f));
            smoothedLevel += (normalized - smoothedLevel) * 0.35f;
            callback.onVolume(smoothedLevel);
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
            if (callback == null) return;
            switch (error) {
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                    callback.onError(VoiceRecognitionManager.ErrorType.PERMISSION);
                    break;
                case SpeechRecognizer.ERROR_NETWORK:
                case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                case SpeechRecognizer.ERROR_SERVER:
                    callback.onError(VoiceRecognitionManager.ErrorType.NETWORK);
                    break;
                case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                    callback.onError(VoiceRecognitionManager.ErrorType.NO_SPEECH);
                    break;
                case SpeechRecognizer.ERROR_NO_MATCH:
                    callback.onError(VoiceRecognitionManager.ErrorType.NO_MATCH);
                    break;
                case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                case SpeechRecognizer.ERROR_TOO_MANY_REQUESTS:
                    callback.onError(VoiceRecognitionManager.ErrorType.BUSY);
                    break;
                case 12: // ERROR_LANGUAGE_NOT_SUPPORTED (API 33)
                case 13: // ERROR_LANGUAGE_UNAVAILABLE (API 33): language pack not downloaded
                    callback.onError(onDevice ? VoiceRecognitionManager.ErrorType.UNAVAILABLE
                            : VoiceRecognitionManager.ErrorType.OTHER);
                    break;
                default:
                    callback.onError(VoiceRecognitionManager.ErrorType.OTHER);
            }
        }

        @Override
        public void onResults(Bundle results) {
            if (!listening) return;
            listening = false;
            releaseLater();
            if (callback == null) return;
            String text = firstResult(results);
            RecognitionAlternatives.set(results == null ? null
                    : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION));
            if (text.isEmpty()) callback.onError(VoiceRecognitionManager.ErrorType.NO_MATCH);
            else callback.onFinal(text);
        }

        @Override
        public void onPartialResults(Bundle partialResults) {
            if (!listening || callback == null) return;
            String text = firstResult(partialResults);
            if (!text.isEmpty()) callback.onPartial(text);
        }

        @Override
        public void onEvent(int eventType, Bundle params) { }
    };
}
