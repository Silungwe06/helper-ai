package com.silungwe.helperai;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.silungwe.helperai.ai.OpenAiCompatibleService;
import com.silungwe.helperai.assistant.AssistantEngine;
import com.silungwe.helperai.assistant.AssistantResponse;
import com.silungwe.helperai.conversation.ConversationManager;
import com.silungwe.helperai.conversation.Message;
import com.silungwe.helperai.permissions.PermissionManager;
import com.silungwe.helperai.settings.AssistantSettings;
import com.silungwe.helperai.ui.ListeningIndicatorView;
import com.silungwe.helperai.ui.MessageAdapter;
import com.silungwe.helperai.util.NetworkUtils;
import com.silungwe.helperai.voice.SpeechOutputManager;
import com.silungwe.helperai.voice.VoiceRecognitionManager;

/**
 * UI controller only: it wires the managers together and reflects state on screen.
 * Speech, TTS, AI, conversation and permission logic live in their own classes.
 */
public class MainActivity extends AppCompatActivity {

    private enum UiState { IDLE, LISTENING, THINKING, SPEAKING }

    private static final int HISTORY_LIMIT = 12;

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

    private UiState uiState = UiState.IDLE;
    private boolean started;
    private Intent pendingIntent;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        settings = new AssistantSettings(this);
        permissions = new PermissionManager(this);
        conversation = new ConversationManager();
        voice = new VoiceRecognitionManager(this);
        speech = new SpeechOutputManager(this);
        engine = new AssistantEngine(this, new OpenAiCompatibleService(this, settings));

        bindViews();
        setupConversationList();
        setupListeners();

        voice.setListener(voiceListener);
        updateMuteIcon();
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
    }

    private void setupConversationList() {
        adapter = new MessageAdapter(conversation);
        LinearLayoutManager lm = new LinearLayoutManager(this);
        lm.setStackFromEnd(true);
        messageList.setLayoutManager(lm);
        messageList.setAdapter(adapter);
        conversation.setListener(new ConversationManager.Listener() {
            @Override
            public void onMessageAdded(int index) {
                adapter.notifyItemInserted(index);
                messageList.smoothScrollToPosition(index);
                updateEmptyState();
            }

            @Override
            public void onCleared() {
                adapter.reset();
                updateEmptyState();
            }
        });
        updateEmptyState();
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
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateAiStatus();
    }

    @Override
    protected void onStop() {
        started = false;
        // Never keep the microphone open or keep talking while in the background.
        voice.cancel();
        speech.stop();
        pendingIntent = null;
        transcriptText.setText("");
        if (uiState == UiState.LISTENING || uiState == UiState.SPEAKING) setState(UiState.IDLE);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        engine.cancel();
        voice.destroy();
        speech.shutdown();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- mic flow

    private void onMicClicked() {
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
                pendingIntent = null;
                startListeningFlow();
                break;
            default:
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
            if (uiState == UiState.LISTENING) submitUserText(text);
        }

        @Override
        public void onError(VoiceRecognitionManager.ErrorType type) {
            transcriptText.setText("");
            switch (type) {
                case PERMISSION:
                    setState(UiState.IDLE);
                    requestMicPermission();
                    break;
                case NO_SPEECH:
                case NO_MATCH:
                    setState(UiState.IDLE, getString(R.string.status_no_speech));
                    break;
                case BUSY:
                    setState(UiState.IDLE, getString(R.string.status_busy));
                    break;
                case NETWORK:
                    setState(UiState.IDLE);
                    conversation.add(Message.Role.ERROR, getString(R.string.error_speech_network));
                    break;
                case UNAVAILABLE:
                    showSpeechUnavailable();
                    break;
                default:
                    setState(UiState.IDLE);
                    conversation.add(Message.Role.ERROR, getString(R.string.error_speech_generic));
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
        voice.cancel();
        speech.stop();
        engine.cancel();
        pendingIntent = null;
        transcriptText.setText("");
    }

    private void submitUserText(String text) {
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return;
        conversation.add(Message.Role.USER, trimmed);
        setState(UiState.THINKING);
        engine.process(trimmed, conversation.recentForModel(HISTORY_LIMIT), new AssistantEngine.Callback() {
            @Override
            public void onResponse(AssistantResponse response) {
                handleResponse(response);
            }
        });
    }

    private void handleResponse(AssistantResponse response) {
        if (isFinishing() || isDestroyed()) return;

        if (response.clearConversation) conversation.clear();
        conversation.add(response.isError ? Message.Role.ERROR : Message.Role.ASSISTANT, response.text);

        boolean canSpeak = started && settings.isVoiceEnabled() && speech.isAvailable();
        pendingIntent = started ? response.followUpIntent : null;
        if (canSpeak) {
            setState(UiState.SPEAKING);
            speech.speak(response.text, new SpeechOutputManager.Callback() {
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
            try {
                startActivity(intent);
            } catch (ActivityNotFoundException | SecurityException e) {
                conversation.add(Message.Role.ERROR, "I couldn't open that app.");
            }
        }
    }

    // ---------------------------------------------------------------- UI state

    private void setState(UiState state) {
        setState(state, null);
    }

    private void setState(UiState state, String statusOverride) {
        uiState = state;
        switch (state) {
            case LISTENING:
                indicator.setState(ListeningIndicatorView.State.LISTENING);
                setMic(R.drawable.ic_stop, R.string.cd_stop);
                statusText.setText(statusOverride != null ? statusOverride : getString(R.string.status_listening));
                break;
            case THINKING:
                indicator.setState(ListeningIndicatorView.State.THINKING);
                setMic(R.drawable.ic_stop, R.string.cd_stop);
                statusText.setText(R.string.status_thinking);
                break;
            case SPEAKING:
                indicator.setState(ListeningIndicatorView.State.SPEAKING);
                setMic(R.drawable.ic_stop, R.string.cd_stop);
                statusText.setText(R.string.status_speaking);
                break;
            default:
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
            text = getString(R.string.ai_status_ready, settings.getModel());
        }
        aiStatusText.setText(text);
        statusDot.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, color)));
    }

    // ---------------------------------------------------------------- settings dialog

    private void showSettingsDialog() {
        View view = getLayoutInflater().inflate(R.layout.dialog_settings, null);
        final EditText key = view.findViewById(R.id.settingsApiKey);
        final EditText endpoint = view.findViewById(R.id.settingsEndpoint);
        final EditText model = view.findViewById(R.id.settingsModel);
        key.setText(settings.getApiKey());
        endpoint.setText(settings.getEndpoint());
        model.setText(settings.getModel());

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
            if (m.isEmpty()) {
                model.setError(getString(R.string.settings_model_error));
                return;
            }
            settings.save(key.getText().toString().trim(), ep, m);
            updateAiStatus();
            dialog.dismiss();
        }));
        dialog.show();
    }
}
