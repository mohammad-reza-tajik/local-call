package com.localcall.call;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import com.localcall.audio.AudioRouter;
import com.localcall.audio.VoiceStream;
import com.localcall.data.IdentityRepository;
import com.localcall.network.ControlChannel;
import com.localcall.network.ControlMessage;
import com.localcall.network.ControlMessage.Type;
import com.localcall.network.PeerDiscovery;
import com.localcall.network.WifiLocks;
import com.localcall.service.CallService;
import java.io.IOException;
import java.net.InetAddress;
import java.util.List;

/**
 * Owns the whole call lifecycle: discovery, ringing, accepting, talking and hanging up.
 *
 * <p>All state lives on one dedicated thread, so the state machine needs no locks. The public
 * methods are safe to call from any thread, and listener callbacks arrive on the main thread.
 */
public final class CallEngine {

    public interface Listener {
        void onPeersChanged(List<Peer> peers);

        void onCallStateChanged(CallState state);

        void onAudioOptionsChanged(boolean muted, boolean speaker);

        void onNotice(Notice notice);
    }

    private static final long DISCOVERY_INTERVAL_MS = 2_000;
    private static final long RING_TIMEOUT_MS = 30_000;
    /** Slightly longer than the caller's, so the caller's hang-up arrives first and we show "missed". */
    private static final long INCOMING_TIMEOUT_MS = 35_000;
    private static final long CALL_RETRY_MS = 1_000;
    private static final long WATCHDOG_INTERVAL_MS = 1_000;
    private static final long LOSS_TIMEOUT_MS = 8_000;
    private static final int BYE_REPEATS = 3;

    private final Context context;
    private final IdentityRepository identityRepository;
    private final Handler handler;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ControlChannel channel;
    private final PeerDiscovery discovery;
    private final AudioRouter router;
    private final WifiLocks wifiLocks;
    private final Ringer ringer;

    private volatile Listener listener;

    // Everything below is touched only on the engine thread.
    private CallState state = CallState.idle();
    private boolean muted;
    private boolean speaker;
    private boolean appVisible;
    private boolean networkRunning;
    private long ringDeadline;
    private VoiceStream voice;

    public CallEngine(Context context, IdentityRepository identityRepository) {
        this.context = context.getApplicationContext();
        this.identityRepository = identityRepository;

        HandlerThread thread = new HandlerThread("call-engine");
        thread.start();
        handler = new Handler(thread.getLooper());

        channel = new ControlChannel(new ControlChannel.Listener() {
            @Override
            public void onMessage(final ControlMessage message, final InetAddress from) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        onControl(message, from);
                    }
                });
            }
        });
        discovery = new PeerDiscovery(channel, new PeerDiscovery.IdentitySource() {
            @Override
            public Identity get() {
                return CallEngine.this.identityRepository.get();
            }
        });
        router = new AudioRouter(this.context);
        wifiLocks = new WifiLocks(this.context);
        ringer = new Ringer(this.context);
    }

    // region Public API

    /** The UI registers while on screen and gets the current state straight away. */
    public void setListener(Listener listener) {
        this.listener = listener;
        if (listener != null) {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    publishPeers();
                    publishState();
                    publishAudio();
                }
            });
        }
    }

    /** Discovery runs while the app is on screen, and for as long as a call is in progress. */
    public void setAppVisible(final boolean visible) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                appVisible = visible;
                syncNetwork();
            }
        });
    }

    public void call(final Peer peer) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                startCall(peer);
            }
        });
    }

    public void accept() {
        handler.post(new Runnable() {
            @Override
            public void run() {
                acceptCall();
            }
        });
    }

    /** Ends, cancels or declines the current call, whichever applies. */
    public void hangup() {
        handler.post(new Runnable() {
            @Override
            public void run() {
                hangUpCall();
            }
        });
    }

    public void setMuted(final boolean value) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                muted = value;
                if (voice != null) voice.setMuted(value);
                publishAudio();
            }
        });
    }

    public void setSpeaker(final boolean on) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                speaker = on;
                if (state.kind == CallState.Kind.ACTIVE) router.setSpeaker(on);
                publishAudio();
            }
        });
    }

    // endregion

    // region Call lifecycle (engine thread)

    private void startCall(Peer peer) {
        if (!state.isIdle()) return;
        if (!hasMicPermission()) {
            notice(Notice.NO_PERMISSION);
            return;
        }
        state = CallState.outgoing(peer);
        publishState();
        CallService.start(context);
        ringDeadline = SystemClock.elapsedRealtime() + RING_TIMEOUT_MS;
        handler.post(ringTick);
    }

    private void acceptCall() {
        if (state.kind != CallState.Kind.INCOMING) return;
        Peer peer = state.peer;
        if (!hasMicPermission()) {
            send(Type.REJECT, peer);
            finishCall(Notice.NO_PERMISSION);
            return;
        }
        send(Type.ACCEPT, peer);
        CallService.start(context);
        startActive(peer);
    }

    private void hangUpCall() {
        switch (state.kind) {
            case INCOMING:
                send(Type.REJECT, state.peer);
                break;
            case OUTGOING:
            case ACTIVE:
                sendBye(state.peer);
                break;
            default:
                return;
        }
        finishCall(null);
    }

    private void startActive(Peer peer) {
        cancelTimers();
        ringer.stop();
        router.enterCallMode(speaker);

        VoiceStream stream = new VoiceStream(peer.address, new VoiceStream.FailureListener() {
            @Override
            public void onFailure(final VoiceStream source, final Exception error) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        onVoiceFailure(source, error);
                    }
                });
            }
        });
        stream.setMuted(muted);
        voice = stream;
        try {
            stream.start();
        } catch (IOException e) {
            sendBye(peer);
            finishCall(Notice.NETWORK_ERROR);
            return;
        }
        state = CallState.active(peer, SystemClock.elapsedRealtime());
        publishState();
        handler.postDelayed(watchdog, WATCHDOG_INTERVAL_MS);
    }

    private void finishCall(Notice notice) {
        cancelTimers();
        ringer.stop();
        if (voice != null) {
            voice.stop();
            voice = null;
            router.exitCallMode();
        }
        muted = false;
        speaker = false;
        state = CallState.idle();
        CallService.stop(context);
        publishState();
        publishAudio();
        if (notice != null) notice(notice);
        syncNetwork();
    }

    private void onVoiceFailure(VoiceStream source, Exception error) {
        if (source != voice || state.kind != CallState.Kind.ACTIVE) return;
        sendBye(state.peer);
        finishCall(error instanceof IOException ? Notice.NETWORK_ERROR : Notice.MIC_ERROR);
    }

    // endregion

    // region Incoming messages (engine thread)

    private void onControl(ControlMessage message, InetAddress from) {
        if (!networkRunning) return;
        if (message.senderId.equals(identityRepository.get().id)) return; // Our own broadcast.

        Peer sender = new Peer(message.senderId, message.senderName, from, SystemClock.elapsedRealtime());
        switch (message.type) {
            case HELLO:
                if (discovery.handle(message, from)) publishPeers();
                break;
            case CALL:
                onCallRequest(sender);
                break;
            case ACCEPT:
                if (state.kind == CallState.Kind.OUTGOING && state.involves(sender)) startActive(sender);
                break;
            case REJECT:
                if (state.kind == CallState.Kind.OUTGOING && state.involves(sender)) {
                    finishCall(Notice.REJECTED);
                }
                break;
            case BYE:
                if (state.involves(sender)) {
                    finishCall(state.kind == CallState.Kind.INCOMING ? Notice.MISSED : Notice.REMOTE_ENDED);
                }
                break;
        }
    }

    private void onCallRequest(Peer sender) {
        if (state.isIdle()) {
            state = CallState.incoming(sender);
            publishState();
            ringer.start();
            handler.postDelayed(incomingTimeout, INCOMING_TIMEOUT_MS);
        } else if (state.kind == CallState.Kind.OUTGOING && state.involves(sender)) {
            // Both sides dialed each other at once: just connect.
            send(Type.ACCEPT, sender);
            startActive(sender);
        } else if (state.kind == CallState.Kind.ACTIVE && state.involves(sender)) {
            // Our ACCEPT was lost and the caller is still ringing: confirm again.
            send(Type.ACCEPT, sender);
        } else if (!state.involves(sender)) {
            send(Type.REJECT, sender); // Busy with someone else.
        }
        // Otherwise we are already ringing for this peer: nothing to do.
    }

    // endregion

    // region Timers (engine thread)

    private final Runnable discoveryTick = new Runnable() {
        @Override
        public void run() {
            discovery.announce();
            if (discovery.prune()) publishPeers();
            handler.postDelayed(this, DISCOVERY_INTERVAL_MS);
        }
    };

    /** While calling out: repeat the CALL message (UDP can drop it) until answered or timed out. */
    private final Runnable ringTick = new Runnable() {
        @Override
        public void run() {
            if (state.kind != CallState.Kind.OUTGOING) return;
            if (SystemClock.elapsedRealtime() >= ringDeadline) {
                sendBye(state.peer);
                finishCall(Notice.NO_ANSWER);
                return;
            }
            send(Type.CALL, state.peer);
            handler.postDelayed(this, CALL_RETRY_MS);
        }
    };

    private final Runnable incomingTimeout = new Runnable() {
        @Override
        public void run() {
            if (state.kind == CallState.Kind.INCOMING) finishCall(Notice.MISSED);
        }
    };

    /** While talking: hang up if the peer has gone silent (phone left Wi-Fi, app killed...). */
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (state.kind != CallState.Kind.ACTIVE || voice == null) return;
            if (SystemClock.elapsedRealtime() - voice.lastHeardAt() > LOSS_TIMEOUT_MS) {
                finishCall(Notice.CONNECTION_LOST);
            } else {
                handler.postDelayed(this, WATCHDOG_INTERVAL_MS);
            }
        }
    };

    private void cancelTimers() {
        handler.removeCallbacks(ringTick);
        handler.removeCallbacks(incomingTimeout);
        handler.removeCallbacks(watchdog);
    }

    // endregion

    // region Networking (engine thread)

    private void syncNetwork() {
        if (appVisible || !state.isIdle()) {
            startNetwork();
        } else {
            stopNetwork();
        }
    }

    private void startNetwork() {
        if (networkRunning) return;
        try {
            channel.start();
        } catch (IOException e) {
            notice(Notice.NETWORK_ERROR);
            return;
        }
        networkRunning = true;
        wifiLocks.acquire();
        handler.post(discoveryTick);
    }

    private void stopNetwork() {
        if (!networkRunning) return;
        networkRunning = false;
        handler.removeCallbacks(discoveryTick);
        channel.stop();
        if (discovery.clear()) publishPeers();
        wifiLocks.release();
    }

    private void send(Type type, Peer peer) {
        Identity me = identityRepository.get();
        channel.send(new ControlMessage(type, me.id, me.name), peer.address);
    }

    /** Sent a few times because UDP can drop packets; the peer's watchdog is the final fallback. */
    private void sendBye(Peer peer) {
        for (int i = 0; i < BYE_REPEATS; i++) send(Type.BYE, peer);
    }

    // endregion

    // region Publishing to the UI (engine thread -> main thread)

    private void publishPeers() {
        final List<Peer> peers = discovery.list();
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                Listener l = listener;
                if (l != null) l.onPeersChanged(peers);
            }
        });
    }

    private void publishState() {
        final CallState snapshot = state;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                Listener l = listener;
                if (l != null) l.onCallStateChanged(snapshot);
            }
        });
    }

    private void publishAudio() {
        final boolean m = muted;
        final boolean s = speaker;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                Listener l = listener;
                if (l != null) l.onAudioOptionsChanged(m, s);
            }
        });
    }

    private void notice(final Notice notice) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                Listener l = listener;
                if (l != null) l.onNotice(notice);
            }
        });
    }

    // endregion

    private boolean hasMicPermission() {
        return context.checkPermission(Manifest.permission.RECORD_AUDIO, Process.myPid(), Process.myUid())
                == PackageManager.PERMISSION_GRANTED;
    }
}
