package com.silungwe.helperai;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;

import com.silungwe.helperai.ai.OpenAiCompatibleService;
import com.silungwe.helperai.ai.ProviderPresets;
import com.silungwe.helperai.assistant.AssistantEngine;
import com.silungwe.helperai.assistant.AssistantResponse;
import com.silungwe.helperai.conversation.ConversationManager;
import com.silungwe.helperai.conversation.ConversationStore;
import com.silungwe.helperai.conversation.Message;
import com.silungwe.helperai.momo.MobileMoneyManager;
import com.silungwe.helperai.offline.OfflinePackDialog;
import com.silungwe.helperai.offline.OfflinePackManager;
import com.silungwe.helperai.permissions.PermissionManager;
import com.silungwe.helperai.settings.AssistantSettings;
import com.silungwe.helperai.util.CrashLogger;
import com.silungwe.helperai.ui.ListeningIndicatorView;
import com.silungwe.helperai.ui.MessageAdapter;
import com.silungwe.helperai.ui.SafeLinearLayoutManager;
import com.silungwe.helperai.util.NetworkUtils;
import com.silungwe.helperai.voice.AudioFocusHelper;
import com.silungwe.helperai.voice.SpeechOutputManager;
import com.silungwe.helperai.voice.VoskRecognitionEngine;
import com.silungwe.helperai.voice.VoiceRecognitionManager;

/**
 * UI controller only: it wires the managers together and reflects state on screen.
 * Speech, TTS, AI, conversation and permission logic live in their own classes.
 */
public class MainActivity extends AppCompatActivity {

    private enum UiState { IDLE, LISTENING, THINKING, SPEAKING }

    private static final int HISTORY_LIMIT = 8;
    private static final int REQUEST_MONEY_PERMISSIONS = 2001;
    /** Greeting plays once per process, never on resume or rotation. */
    private static boolean greeted;

    private ConversationManager conversation;
    private MessageAdapter adapter;
    private VoiceRecognitionManager voice;
    private SpeechOutputManager speech;
    private AssistantEngine engine;
    private PermissionManager permissions;
    private AssistantSettings settings;

    private RecyclerView messageList;
    private View emptyState;
    private TextView transcriptText;
    private TextView statusText;
    private TextView aiStatusText;
    private View statusDot;
    private ListeningIndicatorView indicator;
    private ImageButton micButton;
    private ImageButton muteButton;
    private EditText inputText;
    private View ttsBanner;
    private ImageButton handsFreeButton;

    private AudioFocusHelper audioFocus;
    private final ActivityResultLauncher<String[]> importLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), new ActivityResultCallback<Uri>() {
                @Override
                public void onActivityResult(Uri uri) {
                    if (uri != null) OfflinePackManager.get(MainActivity.this).startImport(uri);
                }
            });
    private final Handler handler = new Handler(Looper.getMainLooper());
    /** True while a hands-free conversation is running (relisten after each reply). */
    private boolean hfActive;
    private int errorStreak;

    private UiState uiState = UiState.IDLE;
    private boolean started;
    private Intent pendingIntent;

    private ConversationStore store;

    // Streaming reply state (main thread only)
    private Message streamMessage;
    private final StringBuilder streamText = new StringBuilder();
    private final StringBuilder sentenceBuf = new StringBuilder();
    private boolean streamSpeaking;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashLogger.install(this);
        setContentView(R.layout.activity_main);

        settings = new AssistantSettings(this);
        permissions = new PermissionManager(this);
        conversation = new ConversationManager();
        store = new ConversationStore(this);
        voice = new VoiceRecognitionManager(this);
        audioFocus = new AudioFocusHelper(this);
        speech = new SpeechOutputManager(this);
        engine = new AssistantEngine(this, new OpenAiCompatibleService(this, settings));

        bindViews();
        setupConversationList();
        restoreMemory();
        String lastCrash = CrashLogger.take(this);
        if (lastCrash != null) {
            // Keep the bubble short: a bubble taller than the screen stresses RecyclerView's layout.
            String shortCrash = lastCrash.length() > 700 ? lastCrash.substring(0, 700) + "..." : lastCrash;
            conversation.add(Message.Role.ERROR, "Helper AI closed unexpectedly last time. Please send this to Claude:\n" + shortCrash);
        }
        setupListeners();

        voice.setListener(voiceListener);
        MobileMoneyManager.get(this).setListener(moneyListener);
        speech.setUnavailableListener(new Runnable() {
            @Override
            public void run() {
                ttsBanner.setVisibility(View.VISIBLE);
            }
        });
        updateMuteIcon();
        updateHandsFreeIcon();
        VoskRecognitionEngine.preload(this);
        updateAiStatus();
        setState(UiState.IDLE);
    }

    private void bindViews() {
        messageList = findViewById(R.id.messageList);
        emptyState = findViewById(R.id.emptyState);
        transcriptText = findViewById(R.id.transcriptText);
        statusText = findViewById(R.id.statusText);
        aiStatusText = findViewById(R.id.aiStatusText);
        statusDot = findViewById(R.id.statusDot);
        indicator = findViewById(R.id.indicator);
        micButton = findViewById(R.id.micButton);
        muteButton = findViewById(R.id.muteButton);
        inputText = findViewById(R.id.inputText);
        ttsBanner = findViewById(R.id.ttsBanner);
        handsFreeButton = findViewById(R.id.handsFreeButton);
    }

    private ConversationManager.Listener conversationListener;

    private void setupConversationList() {
        adapter = new MessageAdapter(conversation);
        SafeLinearLayoutManager lm = new SafeLinearLayoutManager(this);
        lm.setStackFromEnd(true);
        lm.setRecovery(new SafeLinearLayoutManager.Recovery() {
            @Override
            public void onLayoutProblem() {
                // Rebuild the list on the next frame instead of crashing.
                messageList.post(new Runnable() {
                    @Override
                    public void run() {
                        adapter.reset();
                    }
                });
            }
        });
        messageList.setLayoutManager(lm);
        messageList.setAdapter(adapter);
        // No RecyclerView add/remove/change animations: they are what leaves holders half-detached when
        // messages arrive in quick succession. The bubbles still fade in from MessageAdapter.
        messageList.setItemAnimator(null);
        conversationListener = new ConversationManager.Listener() {
            @Override
            public void onMessageAdded(final int index) {
                runWhenListIdle(new Runnable() {
                    @Override
                    public void run() {
                        if (index >= adapter.getItemCount()) {
                            adapter.reset();
                        } else {
                            adapter.notifyItemInserted(index);
                        }
                        messageList.scrollToPosition(Math.max(0, adapter.getItemCount() - 1));
                        updateEmptyState();
                    }
                });
            }

            @Override
            public void onMessageChanged(final int index) {
                runWhenListIdle(new Runnable() {
                    @Override
                    public void run() {
                        if (index < adapter.getItemCount()) adapter.notifyItemChanged(index);
                        messageList.scrollToPosition(Math.max(0, adapter.getItemCount() - 1));
                    }
                });
            }

            @Override
            public void onCleared() {
                store.clear();
                adapter.reset();
                updateEmptyState();
            }
        };
        conversation.setListener(conversationListener);
        updateEmptyState();
    }

    /** Runs {@code r} now, or right after the current layout pass when the list is busy laying out. */
    private void runWhenListIdle(Runnable r) {
        if (messageList.isComputingLayout()) messageList.post(r);
        else r.run();
    }

    /** Brings back the saved conversation from the last run. */
    private void restoreMemory() {
        // Add everything silently, then tell the list once: dozens of single inserts plus scrolls before
        // the first layout is what made RecyclerView lose track of its children.
        conversation.setListener(null);
        for (Message saved : store.load()) {
            Message added = conversation.add(saved.getRole(), saved.getText());
            added.setModelLabel(saved.getModelLabel());
        }
        conversation.setListener(conversationListener);
        adapter.reset();
        messageList.scrollToPosition(Math.max(0, adapter.getItemCount() - 1));
        updateEmptyState();
    }

    private void saveMemory() {
        if (store != null && conversation != null) store.save(conversation.getMessages());
    }

    private void setupListeners() {
        micButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(70).withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        micButton.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                    }
                }).start();
                onMicClicked();
            }
        });

        findViewById(R.id.sendButton).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                submitTyped();
            }
        });

        inputText.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    submitTyped();
                    return true;
                }
                return false;
            }
        });

        findViewById(R.id.settingsButton).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSettingsDialog();
            }
        });

        muteButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean nowEnabled = !settings.isVoiceEnabled();
                settings.setVoiceEnabled(nowEnabled);
                updateMuteIcon();
                if (!nowEnabled && uiState == UiState.SPEAKING) {
                    speech.stop();
                    onSpeechFinished();
                }
            }
        });

        ttsBanner.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openTtsInstall();
            }
        });

        handsFreeButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean on = !settings.isHandsFree();
                settings.setHandsFree(on);
                updateHandsFreeIcon();
                if (!on) endHandsFree(null);
                Toast.makeText(MainActivity.this, on ? R.string.hf_on : R.string.hf_off, Toast.LENGTH_LONG).show();
            }
        });

        View.OnClickListener chipListener = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                interruptAll();
                submitUserText(((TextView) v).getText().toString());
            }
        };
        findViewById(R.id.chip1).setOnClickListener(chipListener);
        findViewById(R.id.chip2).setOnClickListener(chipListener);
        findViewById(R.id.chip3).setOnClickListener(chipListener);
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        if (!greeted) {
            greeted = true;
            greet();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (speech.isFailed()) {
            ttsBanner.setVisibility(View.GONE);
            speech.reinit();
        }
        updateAiStatus();
        MobileMoneyManager.get(this).onAppResumed();
    }

    @Override
    protected void onStop() {
        started = false;
        hfActive = false;
        errorStreak = 0;
        cancelRelisten();
        audioFocus.release();
        // Never keep the microphone open or keep talking while in the background.
        voice.cancel();
        speech.stop();
        pendingIntent = null;
        transcriptText.setText("");
        if (uiState == UiState.LISTENING || uiState == UiState.SPEAKING) setState(UiState.IDLE);
        saveMemory();
        super.onStop();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_BACKGROUND && !voice.isListening()) VoskRecognitionEngine.unloadModel();
    }

    @Override
    protected void onDestroy() {
        MobileMoneyManager.get(this).setListener(null);
        cancelRelisten();
        audioFocus.release();
        engine.cancel();
        voice.destroy();
        speech.shutdown();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- mic flow

    private void onMicClicked() {
        cancelRelisten();
        if (hfActive && uiState != UiState.IDLE) {
            // Any tap during an active hands-free conversation ends it.
            endHandsFree(null);
            return;
        }
        switch (uiState) {
            case LISTENING:
                setState(UiState.LISTENING, getString(R.string.status_processing));
                voice.stopListening();
                break;
            case THINKING:
                engine.cancel();
                setState(UiState.IDLE, getString(R.string.status_cancelled));
                break;
            case SPEAKING:
                speech.stop();
                engine.cancel();
                resetStreamState();
                pendingIntent = null;
                hfActive = settings.isHandsFree();
                errorStreak = 0;
                startListeningFlow();
                break;
            default:
                hfActive = settings.isHandsFree();
                errorStreak = 0;
                startListeningFlow();
        }
    }

    private void startListeningFlow() {
        if (!voice.isAvailable()) {
            showSpeechUnavailable();
            return;
        }
        if (!permissions.hasMicPermission()) {
            requestMicPermission();
            return;
        }
        speech.stop();
        transcriptText.setText("");
        setState(UiState.LISTENING);
        voice.startListening();
    }

    private void requestMicPermission() {
        if (permissions.shouldShowRationale()) {
            new AlertDialog.Builder(this, R.style.HelperDialog)
                    .setTitle(R.string.perm_title)
                    .setMessage(R.string.perm_rationale)
                    .setPositiveButton(R.string.perm_continue, (d, w) -> permissions.requestMicPermission())
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        } else if (permissions.isPermanentlyDenied()) {
            showPermissionSettingsDialog();
        } else {
            permissions.requestMicPermission();
        }
    }

    private void showPermissionSettingsDialog() {
        new AlertDialog.Builder(this, R.style.HelperDialog)
                .setTitle(R.string.perm_title)
                .setMessage(R.string.perm_settings_message)
                .setPositiveButton(R.string.perm_open_settings, (d, w) -> permissions.openAppSettings())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissionsArray, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissionsArray, grantResults);
        if (requestCode == REQUEST_MONEY_PERMISSIONS) {
            MobileMoneyManager.get(this).onPermissionsResult(permissionsArray, grantResults);
            return;
        }
        if (requestCode != PermissionManager.REQUEST_RECORD_AUDIO) return;
        if (permissions.isMicGranted(requestCode, grantResults)) {
            startListeningFlow();
        } else {
            setState(UiState.IDLE, getString(R.string.status_mic_denied));
            if (permissions.isPermanentlyDenied()) showPermissionSettingsDialog();
        }
    }

    private void showSpeechUnavailable() {
        setState(UiState.IDLE);
        conversation.add(Message.Role.ERROR, getString(R.string.error_speech_unavailable));
    }

    private final VoiceRecognitionManager.Listener voiceListener = new VoiceRecognitionManager.Listener() {
        @Override
        public void onListeningStarted() {
            if (uiState == UiState.LISTENING) statusText.setText(R.string.status_listening);
        }

        @Override
        public void onVolumeChanged(float level) {
            indicator.setLevel(level);
        }

        @Override
        public void onPartialResult(String text) {
            transcriptText.setText(text);
        }

        @Override
        public void onFinalResult(String text) {
            transcriptText.setText("");
            if (uiState != UiState.LISTENING) return;
            errorStreak = 0;
            if (hfActive && isStopPhrase(text)) {
                finishWithGoodbye(text);
            } else {
                submitUserText(text);
            }
        }

        @Override
        public void onError(VoiceRecognitionManager.ErrorType type) {
            transcriptText.setText("");
            switch (type) {
                case PERMISSION:
                    hfActive = false;
                    setState(UiState.IDLE);
                    requestMicPermission();
                    break;
                case NO_SPEECH:
                    // Silence timeout ends a hands-free conversation.
                    if (hfActive) endHandsFree(getString(R.string.status_hf_ended));
                    else setState(UiState.IDLE, getString(R.string.status_no_speech));
                    break;
                case NO_MATCH:
                    if (!retryAfterError()) setState(UiState.IDLE, getString(R.string.status_no_speech));
                    break;
                case BUSY:
                    if (!retryAfterError()) setState(UiState.IDLE, getString(R.string.status_busy));
                    break;
                case NETWORK:
                    hfActive = false;
                    setState(UiState.IDLE);
                    conversation.add(Message.Role.ERROR, getString(R.string.error_speech_network));
                    break;
                case UNAVAILABLE:
                    hfActive = false;
                    showSpeechUnavailable();
                    break;
                default:
                    if (!retryAfterError()) {
                        setState(UiState.IDLE);
                        conversation.add(Message.Role.ERROR, getString(R.string.error_speech_generic));
                    }
            }
        }
    };

    // ---------------------------------------------------------------- conversation flow

    private void submitTyped() {
        String text = inputText.getText().toString().trim();
        if (text.isEmpty()) return;
        inputText.setText("");
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(inputText.getWindowToken(), 0);
        interruptAll();
        submitUserText(text);
    }

    private void interruptAll() {
        cancelRelisten();
        voice.cancel();
        speech.stop();
        engine.cancel();
        resetStreamState();
        pendingIntent = null;
        transcriptText.setText("");
    }

    private void submitUserText(String text) {
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return;
        conversation.add(Message.Role.USER, MobileMoneyManager.get(this).sanitizeForHistory(trimmed));
        setState(UiState.THINKING);
        resetStreamState();
        engine.process(trimmed, conversation.recentForModel(HISTORY_LIMIT), new AssistantEngine.Callback() {
            @Override
            public void onResponse(AssistantResponse response) {
                try {
                    handleResponse(response);
                } catch (RuntimeException e) {
                    CrashLogger.record(MainActivity.this, "handleResponse", e);
                }
            }

            @Override
            public void onStreamDelta(String delta) {
                try {
                    handleStreamDelta(delta);
                } catch (RuntimeException e) {
                    CrashLogger.record(MainActivity.this, "stream delta", e);
                }
            }

            @Override
            public void onStreamDone(String fullText, String modelLabel) {
                try {
                    handleStreamDone(fullText, modelLabel);
                } catch (RuntimeException e) {
                    CrashLogger.record(MainActivity.this, "stream done", e);
                    onSpeechFinished();
                }
            }
        });
    }

    // ---------------------------------------------------------------- streaming reply

    private void resetStreamState() {
        streamMessage = null;
        streamSpeaking = false;
        streamText.setLength(0);
        sentenceBuf.setLength(0);
    }

    private void handleStreamDelta(String delta) {
        if (isFinishing() || isDestroyed() || delta == null || delta.isEmpty()) return;
        streamText.append(delta);
        if (streamMessage == null) {
            streamMessage = conversation.add(Message.Role.ASSISTANT, streamText.toString());
            streamSpeaking = started && settings.isVoiceEnabled() && speech.isAvailable();
            if (streamSpeaking) {
                setState(UiState.SPEAKING);
                speech.beginStream(new SpeechOutputManager.Callback() {
                    @Override
                    public void onFinished() {
                        onSpeechFinished();
                    }
                });
            }
        } else {
            streamMessage.setText(streamText.toString());
            conversation.notifyChanged(streamMessage);
        }
        if (streamSpeaking) {
            sentenceBuf.append(delta);
            drainSentences(false);
        }
    }

    private void handleStreamDone(String fullText, String modelLabel) {
        if (isFinishing() || isDestroyed()) return;
        errorStreak = 0;
        if (streamMessage == null) {
            // Nothing was streamed; show and speak the whole answer at once.
            handleResponse(AssistantResponse.reply(fullText));
            return;
        }
        streamMessage.setText(fullText);
        streamMessage.setModelLabel(modelLabel);
        conversation.notifyChanged(streamMessage);
        pendingIntent = null;
        saveMemory();
        boolean wasSpeaking = streamSpeaking;
        streamMessage = null;
        streamSpeaking = false;
        if (wasSpeaking) {
            drainSentences(true);
            speech.endStream();
        } else {
            onSpeechFinished();
        }
    }

    /** Sends every finished sentence in the buffer to the speech queue. */
    private void drainSentences(boolean flush) {
        while (true) {
            int cut = findSentenceEnd(sentenceBuf);
            if (cut < 0) break;
            String piece = sentenceBuf.substring(0, cut);
            sentenceBuf.delete(0, cut);
            speech.enqueueStream(piece);
        }
        if (flush) {
            if (sentenceBuf.toString().trim().length() > 0) speech.enqueueStream(sentenceBuf.toString());
            sentenceBuf.setLength(0);
        }
    }

    /** Index just after the first complete sentence in {@code s}, or -1 when there is none yet. */
    private static int findSentenceEnd(CharSequence s) {
        int n = s.length();
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c == '\n') return i + 1;
            if ((c == '.' || c == '!' || c == '?') && i + 1 < n && Character.isWhitespace(s.charAt(i + 1))) {
                return i + 2;
            }
        }
        if (n > 180) {
            for (int i = 160; i > 40; i--) {
                if (s.charAt(i) == ' ') return i + 1;
            }
        }
        return -1;
    }

    private void handleResponse(AssistantResponse response) {
        if (isFinishing() || isDestroyed()) return;

        if (response.clearConversation) conversation.clear();
        Message added = conversation.add(response.isError ? Message.Role.ERROR : Message.Role.ASSISTANT, response.text);
        if (response.sensitive) added.setSensitive(true);

        if (response.isError) {
            errorStreak++;
            if (errorStreak > 2) hfActive = false;
        } else {
            errorStreak = 0;
        }
        pendingIntent = started ? response.followUpIntent : null;
        saveMemory();
        speakText(response.spokenText != null ? response.spokenText : response.text);
        if (response.permissionsNeeded != null && started) {
            androidx.core.app.ActivityCompat.requestPermissions(this, response.permissionsNeeded,
                    REQUEST_MONEY_PERMISSIONS);
        }
    }

    /** Messages the money manager pushes on its own (USSD results). They may arrive while backgrounded. */
    private final MobileMoneyManager.Listener moneyListener = new MobileMoneyManager.Listener() {
        @Override
        public void onMoneyResponse(AssistantResponse response) {
            if (isFinishing() || isDestroyed()) return;
            Message added = conversation.add(response.isError ? Message.Role.ERROR : Message.Role.ASSISTANT, response.text);
            if (response.sensitive) added.setSensitive(true);
            String spoken = response.spokenText != null ? response.spokenText : response.text;
            // Transaction updates are important: speak them even though the dialer is in front.
            if (settings.isVoiceEnabled() && speech.isAvailable()) {
                speech.speak(spoken, new SpeechOutputManager.Callback() {
                    @Override
                    public void onFinished() { }
                });
            }
        }
    };

    private void speakText(String text) {
        boolean canSpeak = started && settings.isVoiceEnabled() && speech.isAvailable();
        if (canSpeak) {
            setState(UiState.SPEAKING);
            speech.speak(text, new SpeechOutputManager.Callback() {
                @Override
                public void onFinished() {
                    onSpeechFinished();
                }
            });
        } else {
            onSpeechFinished();
        }
    }

    private void onSpeechFinished() {
        if (isFinishing() || isDestroyed()) return;
        setState(UiState.IDLE);
        Intent intent = pendingIntent;
        pendingIntent = null;
        if (intent != null && started) {
            hfActive = false;
            try {
                startActivity(intent);
            } catch (ActivityNotFoundException | SecurityException e) {
                conversation.add(Message.Role.ERROR, "I couldn't open that app.");
            }
            return;
        }
        // Hands-free: listen again only after speech has fully finished.
        if (hfActive && started) scheduleRelisten(450);
    }

    // ---------------------------------------------------------------- greeting / hands-free

    private void greet() {
        String text = getString(settings.isHandsFree() ? R.string.greeting_hf : R.string.greeting_tap);
        conversation.add(Message.Role.ASSISTANT, text);
        hfActive = settings.isHandsFree() && permissions.hasMicPermission() && voice.isAvailable();
        errorStreak = 0;
        speakText(text);
    }

    private final Runnable relistenRunnable = new Runnable() {
        @Override
        public void run() {
            if (!hfActive || !started || isFinishing() || isDestroyed()) return;
            if (uiState != UiState.IDLE) return; // never listen while speaking or thinking
            if (!permissions.hasMicPermission() || !voice.isAvailable()) {
                endHandsFree(null);
                return;
            }
            startListeningFlow();
        }
    };

    private void scheduleRelisten(long delayMs) {
        handler.removeCallbacks(relistenRunnable);
        handler.postDelayed(relistenRunnable, delayMs);
    }

    private void cancelRelisten() {
        handler.removeCallbacks(relistenRunnable);
    }

    /** Stops listening/speaking/thinking and leaves hands-free mode. */
    private void endHandsFree(String status) {
        hfActive = false;
        errorStreak = 0;
        cancelRelisten();
        voice.cancel();
        speech.stop();
        engine.cancel();
        pendingIntent = null;
        transcriptText.setText("");
        setState(UiState.IDLE, status);
    }

    /** Returns true if a retry was scheduled or the session was ended; false when not hands-free. */
    private boolean retryAfterError() {
        if (!hfActive) return false;
        errorStreak++;
        if (errorStreak > 2) {
            endHandsFree(getString(R.string.status_hf_ended));
        } else {
            setState(UiState.IDLE);
            scheduleRelisten(900);
        }
        return true;
    }

    private static boolean isStopPhrase(String text) {
        String t = text.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z' ]", " ").replaceAll("\\s+", " ").trim();
        return t.equals("stop") || t.equals("goodbye") || t.equals("good bye") || t.equals("bye")
                || t.equals("stop listening") || t.equals("stop talking") || t.equals("that's all")
                || t.equals("thats all") || t.equals("end conversation");
    }

    private void finishWithGoodbye(String userText) {
        conversation.add(Message.Role.USER, userText);
        hfActive = false;
        pendingIntent = null;
        String reply = getString(R.string.hf_goodbye_reply);
        conversation.add(Message.Role.ASSISTANT, reply);
        speakText(reply);
    }

    private void openTtsInstall() {
        try {
            startActivity(new Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA));
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
            } catch (ActivityNotFoundException e2) {
                conversation.add(Message.Role.ERROR, getString(R.string.error_tts_install));
            }
        }
    }

    private void updateHandsFreeIcon() {
        boolean on = settings.isHandsFree();
        handsFreeButton.setColorFilter(ContextCompat.getColor(this, on ? R.color.accent_light : R.color.text_hint));
        handsFreeButton.setContentDescription(getString(on ? R.string.cd_handsfree_on : R.string.cd_handsfree_off));
    }

    // ---------------------------------------------------------------- UI state

    private void setState(UiState state) {
        setState(state, null);
    }

    private void setState(UiState state, String statusOverride) {
        uiState = state;
        switch (state) {
            case LISTENING:
                audioFocus.acquire(true);
                indicator.setState(ListeningIndicatorView.State.LISTENING);
                setMic(R.drawable.ic_stop, R.string.cd_stop);
                statusText.setText(statusOverride != null ? statusOverride : getString(R.string.status_listening));
                break;
            case THINKING:
                audioFocus.release();
                indicator.setState(ListeningIndicatorView.State.THINKING);
                setMic(R.drawable.ic_stop, R.string.cd_stop);
                statusText.setText(R.string.status_thinking);
                break;
            case SPEAKING:
                audioFocus.acquire(false);
                indicator.setState(ListeningIndicatorView.State.SPEAKING);
                setMic(R.drawable.ic_stop, R.string.cd_stop);
                statusText.setText(R.string.status_speaking);
                break;
            default:
                audioFocus.release();
                indicator.setState(ListeningIndicatorView.State.IDLE);
                setMic(R.drawable.ic_mic, R.string.cd_start_listening);
                statusText.setText(statusOverride != null ? statusOverride : getString(R.string.status_idle));
        }
    }

    private void setMic(int icon, int description) {
        micButton.setImageResource(icon);
        micButton.setContentDescription(getString(description));
    }

    private void updateEmptyState() {
        emptyState.setVisibility(conversation.size() == 0 ? View.VISIBLE : View.GONE);
    }

    private void updateMuteIcon() {
        boolean on = settings.isVoiceEnabled();
        muteButton.setImageResource(on ? R.drawable.ic_volume_on : R.drawable.ic_volume_off);
        muteButton.setContentDescription(getString(on ? R.string.cd_mute : R.string.cd_unmute));
    }

    private void updateAiStatus() {
        int color;
        String text;
        if (!settings.isAiConfigured()) {
            color = R.color.warning;
            text = getString(R.string.ai_status_basic);
        } else if (!NetworkUtils.isOnline(this)) {
            color = R.color.error;
            text = getString(R.string.ai_status_offline);
        } else {
            color = R.color.success;
            text = getString(R.string.ai_status_ready, settings.getPrimaryModel());
        }
        aiStatusText.setText(text);
        statusDot.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, color)));
    }

    // ---------------------------------------------------------------- settings dialog

    private void showSettingsDialog() {
        View view = getLayoutInflater().inflate(R.layout.dialog_settings, null);
        final TextView providerButton = view.findViewById(R.id.settingsProvider);
        final TextView providerNote = view.findViewById(R.id.settingsProviderNote);
        final EditText key = view.findViewById(R.id.settingsApiKey);
        final EditText endpoint = view.findViewById(R.id.settingsEndpoint);
        final EditText model = view.findViewById(R.id.settingsModel);
        final EditText promptField = view.findViewById(R.id.settingsPrompt);
        final EditText profileField = view.findViewById(R.id.settingsProfile);
        promptField.setHint(AssistantSettings.DEFAULT_SYSTEM_PROMPT);
        promptField.setText(settings.getSystemPromptRaw());
        profileField.setText(settings.getUserProfile());
        view.findViewById(R.id.clearMemoryButton).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                conversation.clear();
                android.widget.Toast.makeText(MainActivity.this, R.string.memory_cleared,
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        final String[] currentProvider = {settings.getProviderId()};
        loadProviderFields(currentProvider[0], providerButton, providerNote, key, endpoint, model);
        providerButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final ProviderPresets.Preset[] all = ProviderPresets.all();
                String[] names = new String[all.length];
                for (int i = 0; i < all.length; i++) names[i] = all[i].name;
                new AlertDialog.Builder(MainActivity.this, R.style.HelperDialog)
                        .setTitle(R.string.settings_provider_label)
                        .setItems(names, (d, which) -> {
                            currentProvider[0] = all[which].id;
                            loadProviderFields(currentProvider[0], providerButton, providerNote, key, endpoint, model);
                        })
                        .show();
            }
        });
        view.findViewById(R.id.ussdButton).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, com.silungwe.helperai.ussd.UssdActivity.class));
            }
        });
        view.findViewById(R.id.packButton).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new OfflinePackDialog(MainActivity.this, new Runnable() {
                    @Override
                    public void run() {
                        voice.resetEngines();
                    }
                }, new Runnable() {
                    @Override
                    public void run() {
                        importLauncher.launch(new String[]{"*/*"});
                    }
                }).show();
            }
        });
        final TextView voiceResult = view.findViewById(R.id.voiceCheckResult);
        view.findViewById(R.id.voiceCheckButton).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                voiceResult.setText(speech.describeVoice() + "\n" + voice.describeEngine());
                voiceResult.setVisibility(View.VISIBLE);
                speech.speak(getString(R.string.voice_check_phrase), new SpeechOutputManager.Callback() {
                    @Override
                    public void onFinished() {
                        voiceResult.setText(speech.describeVoice() + "\n" + voice.describeEngine());
                    }
                });
            }
        });

        final AlertDialog dialog = new AlertDialog.Builder(this, R.style.HelperDialog)
                .setTitle(R.string.settings_title)
                .setView(view)
                .setPositiveButton(R.string.save, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String ep = endpoint.getText().toString().trim();
            String m = model.getText().toString().trim();
            if (!ep.startsWith("https://")) {
                endpoint.setError(getString(R.string.settings_endpoint_error));
                return;
            }
            if (ProviderPresets.splitModels(m).isEmpty()) {
                model.setError(getString(R.string.settings_model_error));
                return;
            }
            settings.saveProvider(currentProvider[0], key.getText().toString().trim(), ep, m);
            settings.setSystemPrompt(promptField.getText().toString());
            settings.setUserProfile(profileField.getText().toString());
            updateAiStatus();
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void loadProviderFields(String providerId, TextView button, TextView note,
                                    EditText key, EditText endpoint, EditText models) {
        ProviderPresets.Preset preset = ProviderPresets.find(providerId);
        button.setText(preset.name);
        note.setText(preset.note);
        key.setText(settings.getApiKey(providerId));
        endpoint.setText(settings.getEndpoint(providerId));
        models.setText(settings.getModels(providerId));
    }
}
