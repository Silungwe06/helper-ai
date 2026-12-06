package com.silungwe.helperai.voice;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.silungwe.helperai.offline.OfflinePackManager;

import org.json.JSONObject;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.IOException;

/** Fully offline recognition with Vosk. Needs the model pack installed (see OfflinePackManager). */
public class VoskRecognitionEngine implements RecognitionEngine {

    private static final int SAMPLE_RATE = 16000;
    private static final long NO_SPEECH_MS = 7000;
    private static final long MAX_MS = 20000;

    private static Model sharedModel;

    private static class Session {
        volatile boolean cancelled;
        volatile boolean finish;
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Session session;
    private Thread thread;

    public VoskRecognitionEngine(Context context) {
        this.context = context.getApplicationContext();
    }

    private static synchronized Model loadModel(File dir) throws IOException {
        if (sharedModel == null) {
            LibVosk.setLogLevel(LogLevel.WARNINGS);
            sharedModel = new Model(dir.getAbsolutePath());
        }
        return sharedModel;
    }

    public static synchronized void unloadModel() {
        if (sharedModel != null) {
            try {
                sharedModel.close();
            } catch (Exception ignored) {
            }
            sharedModel = null;
        }
    }

    public static synchronized boolean isModelLoaded() {
        return sharedModel != null;
    }

    /** Load the model in the background so the first listen starts quickly. */
    public static void preload(final Context context) {
        final Context app = context.getApplicationContext();
        if (!OfflinePackManager.isInstalled(app)) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    loadModel(OfflinePackManager.modelDir(app));
                } catch (Throwable ignored) {
                }
            }
        }, "vosk-preload").start();
    }

    @Override
    public String name() {
        return "Vosk offline recognizer";
    }

    @Override
    public boolean isAvailable() {
        return OfflinePackManager.isInstalled(context);
    }

    @Override
    public void start(final Callback callback) {
        cancel();
        final Session s = new Session();
        session = s;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                record(s, callback);
            }
        }, "vosk-rec");
        thread.start();
    }

    @Override
    public void stop() {
        Session s = session;
        if (s != null) s.finish = true;
    }

    @Override
    public void cancel() {
        Session s = session;
        if (s != null) s.cancelled = true;
        Thread t = thread;
        if (t != null && t.isAlive() && t != Thread.currentThread()) {
            try {
                t.join(400); // let the microphone be released before a new session starts
            } catch (InterruptedException ignored) {
            }
        }
        session = null;
        thread = null;
    }

    @Override
    public void destroy() {
        cancel();
    }

    private void post(final Session s, final Runnable r) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (!s.cancelled) r.run();
            }
        });
    }

    private void fail(Session s, final Callback cb, final VoiceRecognitionManager.ErrorType type) {
        post(s, new Runnable() {
            @Override
            public void run() {
                cb.onError(type);
            }
        });
    }

    private static String text(String json, String key) {
        try {
            return new JSONObject(json).optString(key, "").trim();
        } catch (Exception e) {
            return "";
        }
    }

    private void record(final Session s, final Callback cb) {
        AudioRecord rec = null;
        Recognizer recognizer = null;
        try {
            Model model;
            try {
                model = loadModel(OfflinePackManager.modelDir(context));
            } catch (Throwable t) {
                fail(s, cb, VoiceRecognitionManager.ErrorType.UNAVAILABLE);
                return;
            }
            if (s.cancelled) return;

            int min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            int bufferSize = Math.max(min, 8192) * 2;
            try {
                rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize);
            } catch (SecurityException e) {
                fail(s, cb, VoiceRecognitionManager.ErrorType.PERMISSION);
                return;
            }
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                fail(s, cb, VoiceRecognitionManager.ErrorType.BUSY);
                return;
            }
            recognizer = new Recognizer(model, SAMPLE_RATE);
            rec.startRecording();
            if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                fail(s, cb, VoiceRecognitionManager.ErrorType.BUSY);
                return;
            }
            post(s, new Runnable() {
                @Override
                public void run() {
                    cb.onReady();
                }
            });

            byte[] buf = new byte[4096];
            long start = SystemClock.elapsedRealtime();
            boolean spoke = false;
            String lastPartial = "";
            float level = 0f;

            while (!s.cancelled && !s.finish) {
                int n = rec.read(buf, 0, buf.length);
                if (n < 0) {
                    fail(s, cb, VoiceRecognitionManager.ErrorType.OTHER);
                    return;
                }
                if (n == 0) continue;

                double sum = 0;
                int samples = n / 2;
                for (int i = 0; i + 1 < n; i += 2) {
                    short v = (short) ((buf[i + 1] << 8) | (buf[i] & 0xff));
                    sum += (double) v * v;
                }
                float rms = samples > 0 ? (float) Math.sqrt(sum / samples) : 0f;
                level += (Math.min(1f, rms / 5000f) - level) * 0.35f;
                final float shown = level;
                post(s, new Runnable() {
                    @Override
                    public void run() {
                        cb.onVolume(shown);
                    }
                });

                if (recognizer.acceptWaveForm(buf, n)) {
                    final String t = text(recognizer.getResult(), "text");
                    if (!t.isEmpty()) {
                        post(s, new Runnable() {
                            @Override
                            public void run() {
                                cb.onFinal(t);
                            }
                        });
                        return;
                    }
                } else {
                    final String p = text(recognizer.getPartialResult(), "partial");
                    if (!p.isEmpty()) {
                        spoke = true;
                        if (!p.equals(lastPartial)) {
                            lastPartial = p;
                            post(s, new Runnable() {
                                @Override
                                public void run() {
                                    cb.onPartial(p);
                                }
                            });
                        }
                    }
                }

                long elapsed = SystemClock.elapsedRealtime() - start;
                if (!spoke && elapsed > NO_SPEECH_MS) {
                    fail(s, cb, VoiceRecognitionManager.ErrorType.NO_SPEECH);
                    return;
                }
                if (elapsed > MAX_MS) break;
            }
            if (s.cancelled) return;

            String t = text(recognizer.getFinalResult(), "text");
            if (t.isEmpty()) t = lastPartial;
            final String result = t;
            if (result.isEmpty()) {
                fail(s, cb, VoiceRecognitionManager.ErrorType.NO_MATCH);
            } else {
                post(s, new Runnable() {
                    @Override
                    public void run() {
                        cb.onFinal(result);
                    }
                });
            }
        } catch (Throwable t) {
            fail(s, cb, VoiceRecognitionManager.ErrorType.OTHER);
        } finally {
            if (rec != null) {
                try {
                    rec.stop();
                } catch (Exception ignored) {
                }
                rec.release();
            }
            if (recognizer != null) {
                try {
                    recognizer.close();
                } catch (Exception ignored) {
                }
            }
        }
    }
}
