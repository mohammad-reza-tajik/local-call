package com.localcall.ui;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import com.localcall.LocalCallApp;
import com.localcall.R;
import com.localcall.call.CallEngine;
import com.localcall.call.CallState;
import com.localcall.call.Notice;
import com.localcall.call.Peer;
import com.localcall.data.IdentityRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The only screen: a peers list while idle, and the call controls while a call is in progress. */
public final class MainActivity extends Activity implements CallEngine.Listener {

    private static final int REQUEST_PERMISSIONS = 1;

    private CallEngine engine;
    private IdentityRepository identityRepository;
    private final Handler timerHandler = new Handler(Looper.getMainLooper());

    private PeerAdapter adapter;
    private View peersScreen;
    private View callScreen;
    private TextView visibleAs;

    private AvatarView callAvatar;
    private TextView callName;
    private TextView callStatus;
    private View controlsIncoming;
    private View controlsActive;
    private View controlsEnd;
    private ImageButton muteButton;
    private TextView muteLabel;
    private ImageButton speakerButton;

    private boolean muted;
    private boolean speaker;
    private CallState callState = CallState.idle();

    private final Runnable timerTick = new Runnable() {
        @Override
        public void run() {
            if (callState.kind != CallState.Kind.ACTIVE) return;
            long seconds = Math.max(0, (SystemClock.elapsedRealtime() - callState.startedAt) / 1000);
            callStatus.setText(String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60));
            timerHandler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        // Hardware volume keys control the call volume.
        setVolumeControlStream(AudioManager.STREAM_VOICE_CALL);

        LocalCallApp app = LocalCallApp.from(this);
        engine = app.engine();
        identityRepository = app.identityRepository();

        bindPeersScreen();
        bindCallScreen();
        renderCall(CallState.idle());

        if (savedInstanceState == null) requestPermissionsIfNeeded();
    }

    @Override
    protected void onStart() {
        super.onStart();
        refreshVisibleAs();
        engine.setListener(this);
        engine.setAppVisible(true);
    }

    @Override
    protected void onStop() {
        super.onStop();
        timerHandler.removeCallbacks(timerTick);
        engine.setAppVisible(false);
        engine.setListener(null);
    }

    // region Setup

    private void bindPeersScreen() {
        peersScreen = findViewById(R.id.screen_peers);
        visibleAs = (TextView) findViewById(R.id.visible_as);

        adapter = new PeerAdapter(this, new PeerAdapter.OnCallListener() {
            @Override
            public void onCall(Peer peer) {
                engine.call(peer);
            }
        });
        ListView list = (ListView) findViewById(R.id.peers_list);
        list.setEmptyView(findViewById(R.id.peers_empty));
        list.setAdapter(adapter);

        findViewById(R.id.rename_button).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showRenameDialog();
            }
        });
    }

    private void bindCallScreen() {
        callScreen = findViewById(R.id.screen_call);
        callAvatar = (AvatarView) findViewById(R.id.call_avatar);
        callName = (TextView) findViewById(R.id.call_name);
        callStatus = (TextView) findViewById(R.id.call_status);
        controlsIncoming = findViewById(R.id.controls_incoming);
        controlsActive = findViewById(R.id.controls_active);
        controlsEnd = findViewById(R.id.controls_end);
        muteButton = (ImageButton) findViewById(R.id.mute_button);
        muteLabel = (TextView) findViewById(R.id.mute_label);
        speakerButton = (ImageButton) findViewById(R.id.speaker_button);

        findViewById(R.id.accept_button).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                engine.accept();
            }
        });
        View.OnClickListener hangup = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                engine.hangup();
            }
        };
        findViewById(R.id.decline_button).setOnClickListener(hangup);
        findViewById(R.id.end_button).setOnClickListener(hangup);

        muteButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                engine.setMuted(!muted);
            }
        });
        speakerButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                engine.setSpeaker(!speaker);
            }
        });
    }

    private void requestPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT < 23) return; // Granted at install time.
        List<String> missing = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]), REQUEST_PERMISSIONS);
        }
    }

    // endregion

    // region CallEngine.Listener (main thread)

    @Override
    public void onPeersChanged(List<Peer> peers) {
        adapter.setPeers(peers);
    }

    @Override
    public void onCallStateChanged(CallState state) {
        renderCall(state);
    }

    @Override
    public void onAudioOptionsChanged(boolean muted, boolean speaker) {
        this.muted = muted;
        this.speaker = speaker;
        renderAudioButtons();
    }

    @Override
    public void onNotice(Notice notice) {
        Toast.makeText(this, messageFor(notice), Toast.LENGTH_SHORT).show();
    }

    // endregion

    // region Rendering

    private void renderCall(CallState state) {
        callState = state;
        boolean idle = state.isIdle();
        peersScreen.setVisibility(idle ? View.VISIBLE : View.GONE);
        callScreen.setVisibility(idle ? View.GONE : View.VISIBLE);
        timerHandler.removeCallbacks(timerTick);
        if (idle) return;

        callAvatar.setName(state.peer.name);
        callName.setText(state.peer.name);
        controlsIncoming.setVisibility(state.kind == CallState.Kind.INCOMING ? View.VISIBLE : View.GONE);
        controlsActive.setVisibility(state.kind == CallState.Kind.ACTIVE ? View.VISIBLE : View.GONE);
        controlsEnd.setVisibility(state.kind == CallState.Kind.INCOMING ? View.GONE : View.VISIBLE);

        switch (state.kind) {
            case INCOMING:
                callStatus.setText(R.string.call_incoming);
                break;
            case OUTGOING:
                callStatus.setText(R.string.call_calling);
                break;
            case ACTIVE:
                timerTick.run();
                break;
            default:
                break;
        }
    }

    private void renderAudioButtons() {
        muteButton.setBackgroundResource(muted ? R.drawable.bg_btn_light : R.drawable.bg_btn_neutral);
        muteButton.setImageResource(muted ? R.drawable.ic_mic_off_dark : R.drawable.ic_mic);
        muteLabel.setText(muted ? R.string.call_unmute : R.string.call_mute);

        speakerButton.setBackgroundResource(speaker ? R.drawable.bg_btn_light : R.drawable.bg_btn_neutral);
        speakerButton.setImageResource(speaker ? R.drawable.ic_volume_up_dark : R.drawable.ic_volume_up);
    }

    private void refreshVisibleAs() {
        visibleAs.setText(getString(R.string.peers_visible_as, identityRepository.get().name));
    }

    private int messageFor(Notice notice) {
        switch (notice) {
            case REJECTED: return R.string.notice_rejected;
            case NO_ANSWER: return R.string.notice_no_answer;
            case MISSED: return R.string.notice_missed;
            case REMOTE_ENDED: return R.string.notice_remote_ended;
            case CONNECTION_LOST: return R.string.notice_connection_lost;
            case MIC_ERROR: return R.string.notice_mic_error;
            case NO_PERMISSION: return R.string.notice_permission_denied;
            default: return R.string.notice_network_error;
        }
    }

    // endregion

    /** Themed card with a live avatar preview; Save is disabled while the name is empty. */
    private void showRenameDialog() {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_rename);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);

        final AvatarView preview = (AvatarView) dialog.findViewById(R.id.rename_avatar);
        final EditText input = (EditText) dialog.findViewById(R.id.rename_input);
        final View save = dialog.findViewById(R.id.rename_save);

        String current = identityRepository.get().name;
        input.setText(current);
        input.selectAll();
        preview.setName(current);

        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                String name = s.toString().trim();
                preview.setName(name);
                save.setEnabled(!name.isEmpty());
                save.setAlpha(name.isEmpty() ? 0.4f : 1f);
            }
        });

        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                identityRepository.rename(input.getText().toString());
                refreshVisibleAs();
                dialog.dismiss();
            }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE && save.isEnabled()) save.performClick();
                return true;
            }
        });
        dialog.findViewById(R.id.rename_cancel).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        dialog.show();
    }
}
