package com.silungwe.helperai.voice;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;

/** Requests transient audio focus while the assistant listens (exclusive) or speaks (ducking). */
public class AudioFocusHelper {
    private static final int NONE = 0;
    private static final int DUCK = 1;
    private static final int EXCLUSIVE = 2;

    private final AudioManager audioManager;
    private AudioFocusRequest request;
    private int held = NONE;

    private final AudioManager.OnAudioFocusChangeListener changeListener = new AudioManager.OnAudioFocusChangeListener() {
        @Override
        public void onAudioFocusChange(int focusChange) {
            // Transient transport; nothing to do. Focus is re-requested on the next state change.
        }
    };

    public AudioFocusHelper(Context context) {
        audioManager = (AudioManager) context.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
    }

    /** exclusive = true pauses other audio (listening); false only ducks it (speaking). */
    public void acquire(boolean exclusive) {
        int want = exclusive ? EXCLUSIVE : DUCK;
        if (audioManager == null || held == want) return;
        release();
        int gain = exclusive ? AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
                : AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK;
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
        AudioFocusRequest req = new AudioFocusRequest.Builder(gain)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(changeListener)
                .build();
        int result = audioManager.requestAudioFocus(req);
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            request = req;
            held = want;
        }
    }

    public void release() {
        if (audioManager != null && request != null) {
            audioManager.abandonAudioFocusRequest(request);
        }
        request = null;
        held = NONE;
    }
}
