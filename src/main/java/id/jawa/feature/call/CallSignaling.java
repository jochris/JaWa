package id.jawa.feature.call;

import com.google.protobuf.ByteString;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.Bytes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class CallSignaling {

    public enum Kind {
        OFFER, OFFER_NOTICE, PREACCEPT, ACCEPT, REJECT, TERMINATE,
        TRANSPORT, RELAY_LATENCY, MUTE, HEARTBEAT, UNKNOWN
    }

    public enum State {
        OUTGOING, INCOMING, RINGING, ACCEPTED, ENDED
    }

    public record Event(Kind kind, String callId, String creator, String from,
                        String stanzaId, long timestamp, boolean video,
                        List<Integer> audioRates, String reason,
                        String muteState, BinaryNode raw) {
        public Event {
            audioRates = audioRates == null ? List.of() : List.copyOf(audioRates);
        }
    }

    public record Info(String callId, String peerJid, String creator,
                       boolean outgoing, boolean video, State state,
                       byte[] callKey) {
        public Info withState(State next) {
            return new Info(callId, peerJid, creator, outgoing, video, next, callKey);
        }

        public Info withCallKey(byte[] key) {
            return new Info(callId, peerJid, creator, outgoing, video, state, key);
        }
    }

    private static final byte[] CAPABILITY =
        {0x01, 0x05, (byte) 0xf7, 0x09, (byte) 0xe0, (byte) 0xbb, 0x13};
    private static final byte[] CAPABILITY_VIDEO =
        {0x01, 0x05, (byte) 0xf7, 0x09, (byte) 0xe0, (byte) 0xfa, 0x13};
    private static final byte[] CAPABILITY_PREACCEPT =
        {0x01, 0x05, (byte) 0xf7, 0x09, (byte) 0xe0, (byte) 0xbb, 0x07};

    private CallSignaling() {}

    public static String newCallId() {
        return Bytes.toHex(Bytes.random(16)).toUpperCase();
    }

    public static byte[] newCallKey() {
        return Bytes.random(32);
    }

    public static Wa.Message callKeyMessage(byte[] callKey) {
        Objects.requireNonNull(callKey);
        if (callKey.length != 32) {
            throw new IllegalArgumentException("call key must be 32 bytes");
        }
        return Wa.Message.newBuilder()
            .setCall(Wa.Message.Call.newBuilder()
                .setCallKey(ByteString.copyFrom(callKey)))
            .build();
    }

    public static byte[] extractCallKey(Wa.Message message) {
        if (message == null || !message.hasCall()) return null;
        byte[] key = message.getCall().getCallKey().toByteArray();
        return key.length == 32 ? key : null;
    }

    public static Event parse(BinaryNode stanza) {
        if (stanza == null || !"call".equals(stanza.tag())) return null;
        BinaryNode action = null;
        Kind kind = Kind.UNKNOWN;
        for (BinaryNode child : stanza.childrenList()) {
            Kind found = kindOf(child.tag());
            if (found != Kind.UNKNOWN) {
                action = child;
                kind = found;
                break;
            }
        }
        if (action == null) return null;
        List<Integer> rates = new ArrayList<>();
        for (BinaryNode audio : action.children("audio")) {
            try {
                rates.add(Integer.parseInt(audio.attr("rate", "0")));
            } catch (NumberFormatException ignored) {}
        }
        long timestamp = 0;
        try {
            timestamp = Long.parseLong(stanza.attr("t", "0"));
        } catch (NumberFormatException ignored) {}
        boolean video = action.child("video") != null
            || "video".equals(action.attr("media"));
        return new Event(kind, action.attr("call-id"), action.attr("call-creator"),
            stanza.attr("from"), stanza.attr("id"), timestamp, video, rates,
            action.attr("reason"), action.attr("mute-state"), stanza);
    }

    private static Kind kindOf(String tag) {
        return switch (tag) {
            case "offer" -> Kind.OFFER;
            case "offer_notice" -> Kind.OFFER_NOTICE;
            case "preaccept" -> Kind.PREACCEPT;
            case "accept" -> Kind.ACCEPT;
            case "reject" -> Kind.REJECT;
            case "terminate" -> Kind.TERMINATE;
            case "transport" -> Kind.TRANSPORT;
            case "relaylatency" -> Kind.RELAY_LATENCY;
            case "mute_v2" -> Kind.MUTE;
            case "heartbeat" -> Kind.HEARTBEAT;
            default -> Kind.UNKNOWN;
        };
    }

    private static BinaryNode audio(int rate) {
        return new BinaryNode("audio",
            Map.of("enc", "opus", "rate", Integer.toString(rate)), null);
    }

    private static BinaryNode capability(boolean video) {
        return new BinaryNode("capability", Map.of("ver", "1"),
            (video ? CAPABILITY_VIDEO : CAPABILITY).clone());
    }

    private static BinaryNode action(String tag, String callId, String creator,
                                     Map<String, String> extra,
                                     List<BinaryNode> children) {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("call-id", callId);
        attrs.put("call-creator", creator);
        if (extra != null) attrs.putAll(extra);
        return new BinaryNode(tag, attrs, children);
    }

    private static BinaryNode envelope(String stanzaId, String to, BinaryNode action) {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", to);
        if (stanzaId != null) attrs.put("id", stanzaId);
        return new BinaryNode("call", attrs, List.of(action));
    }

    public static BinaryNode offer(String stanzaId, String peerJid, String callId,
                                   String creator, boolean video,
                                   byte[] privacyToken, BinaryNode keyNode,
                                   byte[] deviceIdentity) {
        List<BinaryNode> children = new ArrayList<>();
        if (privacyToken != null && privacyToken.length > 0) {
            children.add(new BinaryNode("privacy", Map.of(), privacyToken));
        }
        children.add(audio(8000));
        children.add(audio(16000));
        if (video) children.add(new BinaryNode("video", Map.of(), null));
        children.add(new BinaryNode("net", Map.of("medium", "3"), null));
        children.add(capability(video));
        children.add(Objects.requireNonNull(keyNode));
        children.add(new BinaryNode("encopt", Map.of("keygen", "2"), null));
        if (deviceIdentity != null && deviceIdentity.length > 0) {
            children.add(new BinaryNode("device-identity", Map.of(), deviceIdentity));
        }
        return envelope(stanzaId, peerJid,
            action("offer", callId, creator, null, children));
    }

    public static BinaryNode preaccept(String stanzaId, String peerJid,
                                       String callId, String creator, boolean video) {
        List<BinaryNode> children = new ArrayList<>();
        children.add(audio(8000));
        if (video) children.add(new BinaryNode("video", Map.of(), null));
        children.add(new BinaryNode("encopt", Map.of("keygen", "2"), null));
        children.add(new BinaryNode("capability", Map.of("ver", "1"),
            CAPABILITY_PREACCEPT.clone()));
        return envelope(stanzaId, peerJid,
            action("preaccept", callId, creator, null, children));
    }

    public static BinaryNode accept(String stanzaId, String peerJid,
                                    String callId, String creator, boolean video) {
        List<BinaryNode> children = new ArrayList<>();
        children.add(audio(8000));
        if (video) children.add(new BinaryNode("video", Map.of(), null));
        children.add(new BinaryNode("net", Map.of("medium", "2"), null));
        children.add(new BinaryNode("encopt", Map.of("keygen", "2"), null));
        children.add(capability(video));
        return envelope(stanzaId, peerJid,
            action("accept", callId, creator, null, children));
    }

    public static BinaryNode reject(String stanzaId, String peerJid,
                                    String callId, String creator) {
        return envelope(stanzaId, peerJid,
            action("reject", callId, creator, null, null));
    }

    public static BinaryNode terminate(String stanzaId, String peerJid,
                                       String callId, String creator, String reason) {
        Map<String, String> extra = reason == null || reason.isBlank()
            ? null : Map.of("reason", reason);
        return envelope(stanzaId, peerJid,
            action("terminate", callId, creator, extra, null));
    }

    public static BinaryNode mute(String stanzaId, String peerJid,
                                  String callId, String creator, boolean muted) {
        return envelope(stanzaId, peerJid, action("mute_v2", callId, creator,
            Map.of("mute-state", muted ? "1" : "0"), null));
    }

    public static BinaryNode relayLatency(String stanzaId, String peerJid,
                                          String callId, String creator,
                                          CallMedia.Endpoint endpoint,
                                          long rttMs,
                                          List<String> destinationJids) {
        long latency = 0x02000000L | Math.max(1, Math.min(65535, rttMs));
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("latency", Long.toString(latency));
        if (endpoint.relayName() != null) {
            attrs.put("relay_name", endpoint.relayName());
        }
        List<BinaryNode> children = new ArrayList<>();
        children.add(new BinaryNode("te", attrs, endpoint.blob()));
        if (destinationJids != null && !destinationJids.isEmpty()) {
            List<BinaryNode> destinations = new ArrayList<>();
            for (String jid : destinationJids) {
                destinations.add(new BinaryNode("to", Map.of("jid", jid), null));
            }
            children.add(new BinaryNode("destination", Map.of(), destinations));
        }
        return envelope(stanzaId, peerJid,
            action("relaylatency", callId, creator, null, children));
    }

    public static BinaryNode transport(String stanzaId, String peerJid,
                                       String callId, String creator,
                                       CallMedia.Endpoint endpoint) {
        BinaryNode te = new BinaryNode("te", Map.of("priority", "1"),
            endpoint.blob());
        return envelope(stanzaId, peerJid,
            action("transport", callId, creator, null, List.of(te)));
    }

    public static BinaryNode heartbeat(String stanzaId, String callId, String creator) {
        return envelope(stanzaId, callId + "@call",
            action("heartbeat", callId, creator, null, null));
    }

    public static BinaryNode offerReceipt(Event event) {
        BinaryNode offer = new BinaryNode("offer", Map.of(
            "call-id", event.callId(),
            "call-creator", event.creator()), null);
        return new BinaryNode("receipt", Map.of(
            "to", event.from(),
            "id", event.stanzaId()), List.of(offer));
    }
}
