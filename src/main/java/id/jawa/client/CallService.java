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
        return client.callOps.startCall(peerJid, false);
    }

    public CompletableFuture<CallSignaling.Info> start(String peerJid, boolean video) {
        return client.callOps.startCall(peerJid, video);
    }

    public CompletableFuture<Void> preaccept(String callId) {
        return client.callOps.preacceptCall(callId);
    }

    public CompletableFuture<Void> accept(String callId) {
        return client.callOps.acceptCall(callId);
    }

    public CompletableFuture<Void> reject(String callId) {
        return client.callOps.rejectCall(callId);
    }

    public CompletableFuture<Void> terminate(String callId) {
        return client.callOps.terminateCall(callId, null);
    }

    public CompletableFuture<Void> terminate(String callId, String reason) {
        return client.callOps.terminateCall(callId, reason);
    }

    public CompletableFuture<Void> mute(String callId, boolean muted) {
        return client.callOps.muteCall(callId, muted);
    }

    public CallMedia.Relay relay(String callId) {
        return client.callOps.callRelay(callId);
    }

    public CompletableFuture<CallMedia.Session> startMedia(
            String callId, CallMedia.Listener listener) {
        return client.callOps.startCallMedia(callId, listener);
    }

    public CallMedia.Session media(String callId) {
        return client.callOps.callMedia(callId);
    }

    public List<CallSignaling.Info> active() {
        return client.callOps.activeCalls();
    }
}
