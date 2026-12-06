package com.silungwe.helperai.voice;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Text-to-speech wrapper. Call from the main thread; callbacks arrive on the main thread. */
public class SpeechOutputManager {

    public interface Callback {
        /** Called once when the utterance finished, failed, or could not be spoken at all. */
        void onFinished();
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<String, Callback> callbacks = new ConcurrentHashMap<>();
    private final Context appContext;
    private Runnable unavailableListener;
    private TextToSpeech tts;
    private volatile boolean ready;
    private volatile boolean failed;
    private volatile String lastEvent = "nothing spoken yet";
    private String queuedId;
    private String queuedText;

    public SpeechOutputManager(Context context) {
        appContext = context.getApplicationContext();
        init();
    }

    private void init() {
        tts = new TextToSpeech(appContext, new TextToSpeech.OnInitListener() {
            @Override
            public void onInit(final int status) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        handleInit(status);
                    }
                });
            }
        });
    }

    private void handleInit(int status) {
        if (tts == null) return;
        if (status != TextToSpeech.SUCCESS) {
            failInit();
            return;
        }
        int result = tts.setLanguage(Locale.getDefault());
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            result = tts.setLanguage(Locale.US);
        }
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            failInit();
            return;
        }
        preferOfflineVoice();
        tts.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build());
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String utteranceId) { lastEvent = "speaking started"; }
            @Override public void onDone(String utteranceId) { lastEvent = "finished OK"; finish(utteranceId); }
            @Override public void onError(String utteranceId) { lastEvent = "ERROR (unknown)"; finish(utteranceId); }
            @Override public void onError(String utteranceId, int errorCode) { lastEvent = "ERROR code " + errorCode; finish(utteranceId); }
            @Override public void onStop(String utteranceId, boolean interrupted) { lastEvent = "stopped"; finish(utteranceId); }
        });
        ready = true;
        if (queuedText != null) {
            String id = queuedId;
            String text = queuedText;
            queuedId = null;
            queuedText = null;
            speakNow(id, text);
        }
    }

    /** If the default voice needs internet, switch to an installed offline voice of the same language. */
    private void preferOfflineVoice() {
        try {
            Voice current = tts.getVoice();
            if (current == null || !current.isNetworkConnectionRequired()) return;
            java.util.Set<Voice> voices = tts.getVoices();
            if (voices == null) return;
            for (Voice v : voices) {
                if (v.getLocale().getLanguage().equals(current.getLocale().getLanguage())
                        && !v.isNetworkConnectionRequired()
                        && !v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) {
                    tts.setVoice(v);
                    return;
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void failInit() {
        failed = true;
        if (queuedId != null) finish(queuedId);
        queuedId = null;
        queuedText = null;
        if (unavailableListener != null) unavailableListener.run();
    }

    /** Called (main thread) when the TTS engine or its voice data is missing or failed to start. */
    public void setUnavailableListener(Runnable listener) {
        unavailableListener = listener;
        if (failed && listener != null) listener.run();
    }

    public boolean isFailed() {
        return failed;
    }

    /** Re-create the engine, e.g. after the user installed voice data. */
    public void reinit() {
        callbacks.clear();
        queuedId = null;
        queuedText = null;
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {
            }
            tts = null;
        }
        ready = false;
        failed = false;
        init();
    }

    /** Human-readable engine/voice report for the "Voice check" in Settings. */
    public String describeVoice() {
        if (tts == null || failed) {
            return "Text-to-speech is not available. Install voice data (tap the banner on the main screen).";
        }
        StringBuilder sb = new StringBuilder();
        AudioManager am = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            sb.append("Media volume: ").append(am.getStreamVolume(AudioManager.STREAM_MUSIC))
                    .append("/").append(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).append("\n");
        }
        sb.append("Last speech: ").append(lastEvent).append("\n");
        String engine = null;
        try {
            engine = tts.getDefaultEngine();
        } catch (Exception ignored) {
        }
        sb.append("Engine: ").append(engine == null ? "unknown" : engine);
        Voice v = null;
        try {
            v = tts.getVoice();
        } catch (Exception ignored) {
        }
        if (v == null) {
            sb.append("\nVoice: default (details not reported by this engine)");
        } else {
            sb.append("\nVoice: ").append(v.getName());
            sb.append("\nLanguage: ").append(v.getLocale());
            sb.append("\nWorks offline: ").append(v.isNetworkConnectionRequired()
                    ? "NO - this voice needs internet. Install offline voice data."
                    : "yes");
        }
        return sb.toString();
    }

    /** False when no usable text-to-speech engine/voice is installed on the device. */
    public boolean isAvailable() {
        return !failed && tts != null;
    }

    public void speak(String text, Callback callback) {
        callbacks.clear();
        String clean = sanitize(text);
        if (!isAvailable() || clean.isEmpty()) {
            if (callback != null) postFinished(callback);
            return;
        }
        String id = UUID.randomUUID().toString();
        if (callback != null) callbacks.put(id, callback);
        if (!ready) {
            queuedId = id;
            queuedText = clean;
            return;
        }
        speakNow(id, clean);
    }

    private void speakNow(String id, String text) {
        int max = TextToSpeech.getMaxSpeechInputLength();
        if (text.length() >= max) text = text.substring(0, max - 1);
        int result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id);
        if (result == TextToSpeech.ERROR) {
            lastEvent = "speak() call failed";
            finish(id);
        }
    }

    /** Stop speaking immediately. Pending callbacks are discarded, not invoked. */
    public void stop() {
        callbacks.clear();
        queuedId = null;
        queuedText = null;
        if (tts != null) tts.stop();
    }

    public void shutdown() {
        callbacks.clear();
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
        ready = false;
    }

    private void finish(String id) {
        if (id == null) return;
        Callback cb = callbacks.remove(id);
        if (cb != null) postFinished(cb);
    }

    private void postFinished(final Callback cb) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                cb.onFinished();
            }
        });
    }

    private static String sanitize(String text) {
        if (text == null) return "";
        return text.replaceAll("https?://\\S+", " link ")
                .replaceAll("[*_#`>~|]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }
}
