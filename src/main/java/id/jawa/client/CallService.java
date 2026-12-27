package id.jawa.client;

import id.jawa.feature.call.CallMedia;
import id.jawa.feature.call.CallSignaling;

import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class CallService {

    private final JaWaClient client;

    CallService(JaWaClient client) {
        this.client = client;
    }

    public CompletableFuture<CallSignaling.Info> start(String peerJid) {
        return client.startCall(peerJid, false);
    }

    public CompletableFuture<CallSignaling.Info> start(String peerJid, boolean video) {
        return client.startCall(peerJid, video);
    }

    public CompletableFuture<Void> preaccept(String callId) {
        return client.preacceptCall(callId);
    }

    public CompletableFuture<Void> accept(String callId) {
        return client.acceptCall(callId);
    }

    public CompletableFuture<Void> reject(String callId) {
        return client.rejectCall(callId);
    }

    public CompletableFuture<Void> terminate(String callId) {
        return client.terminateCall(callId, null);
    }

    public CompletableFuture<Void> terminate(String callId, String reason) {
        return client.terminateCall(callId, reason);
    }

    public CompletableFuture<Void> mute(String callId, boolean muted) {
        return client.muteCall(callId, muted);
    }

    public CallMedia.Relay relay(String callId) {
        return client.callRelay(callId);
    }

    public CompletableFuture<CallMedia.Session> startMedia(
            String callId, CallMedia.Listener listener) {
        return client.startCallMedia(callId, listener);
    }

    public CallMedia.Session media(String callId) {
        return client.callMedia(callId);
    }

    public List<CallSignaling.Info> active() {
        return client.activeCalls();
    }
}
