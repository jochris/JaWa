package id.jawa.feature.messaging;


import com.google.protobuf.InvalidProtocolBufferException;
import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.Jid;
import id.jawa.domain.model.PrivacyToken;
import id.jawa.feature.identity.PrivacyTokenStanzas;
import id.jawa.feature.signal.JaWaProtocolStore;
import id.jawa.feature.signal.PqxdhSession;
import id.jawa.feature.signal.SessionBootstrap;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.whispersystems.libsignal.SessionCipher;
import org.whispersystems.libsignal.SignalProtocolAddress;
import org.whispersystems.libsignal.UntrustedIdentityException;
import org.whispersystems.libsignal.protocol.CiphertextMessage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Objects;

public final class MessageSender {

    private static final Logger LOG = LoggerFactory.getLogger(MessageSender.class);

    private MessageSender() {}

    private record EncryptedPayload(String type, byte[] ciphertext, boolean pq) {}

    static boolean isOwnIdentity(Jid candidate, AuthCreds creds) {
        if (candidate == null || creds == null) return false;
        Jid me = Jid.parse(creds.meJid);
        if (me != null && candidate.user().equals(me.user())
                && Jid.SERVER_WHATSAPP.equals(candidate.server())) return true;
        Jid lid = Jid.parse(creds.meLid);
        return lid != null && candidate.user().equals(lid.user())
            && Jid.SERVER_LID.equals(candidate.server());
    }

    private static EncryptedPayload encryptFor(JaWaProtocolStore store, Jid jid,
                                               byte[] plaintext)
            throws UntrustedIdentityException {
        if (Jid.SERVER_LID.equals(jid.server())
                && PqxdhSession.hasSession(store.sessionStorage(), jid)) {
            PqxdhSession.Encrypted encrypted = PqxdhSession.encrypt(
                store.sessionStorage(), jid, plaintext);
            return new EncryptedPayload(encrypted.type(), encrypted.ciphertext(), true);
        }
        SignalProtocolAddress addr = SessionBootstrap.addressFor(jid);
        CiphertextMessage ct = new SessionCipher(store, addr).encrypt(plaintext);
        String type = ct.getType() == CiphertextMessage.PREKEY_TYPE ? "pkmsg" : "msg";
        return new EncryptedPayload(type, ct.serialize(), false);
    }

    private static Map<String, String> encAttrs(EncryptedPayload payload) {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("v", "2");
        attrs.put("type", payload.type());
        if (payload.pq()) attrs.put("session_type", "pq");
        return attrs;
    }

    public record CallKeyNode(BinaryNode node, List<String> failedRecipients,
                              boolean includeDeviceIdentity) {}

    public static CallKeyNode buildCallKeyNode(JaWaProtocolStore store,
                                               List<String> deviceJids,
                                               Wa.Message callKeyMessage) {
        Objects.requireNonNull(store);
        Objects.requireNonNull(callKeyMessage);
        byte[] plaintext = MessageEncoder.encode(callKeyMessage);
        List<BinaryNode> destinations = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        boolean includeDeviceIdentity = false;
        BinaryNode single = null;
        for (String dj : deviceJids) {
            Jid jid = Jid.parse(dj);
            if (jid == null) continue;
            try {
                EncryptedPayload payload = encryptFor(store, jid, plaintext);
                if ("pkmsg".equals(payload.type())) includeDeviceIdentity = true;
                Map<String, String> attrs = encAttrs(payload);
                attrs.put("count", "0");
                BinaryNode enc = new BinaryNode("enc", attrs, payload.ciphertext());
                single = enc;
                destinations.add(new BinaryNode("to", Map.of("jid", dj), List.of(enc)));
            } catch (UntrustedIdentityException | IllegalArgumentException | IllegalStateException e) {
                failed.add(dj);
                LOG.warn("Call key encrypt failed for {}: {}", dj, e.toString());
            }
        }
        if (destinations.isEmpty()) {
            throw new IllegalStateException("No call recipients could be encrypted for");
        }
        BinaryNode node = destinations.size() == 1
            ? single
            : new BinaryNode("destination", Map.of(), destinations);
        return new CallKeyNode(node, List.copyOf(failed), includeDeviceIdentity);
    }

    public static Result buildStanza(JaWaProtocolStore store,
                                     AuthCreds creds,
                                     String msgId,
                                     String recipientBareJid,
                                     List<String> deviceJids,
                                     Wa.Message message) {
        Objects.requireNonNull(store);
        Objects.requireNonNull(creds);
        Objects.requireNonNull(message);

        Jid myJid = Jid.parse(recipientBareJid.endsWith("@lid") && creds.meLid != null && !creds.meLid.isBlank() ? creds.meLid : creds.meJid);
        if (myJid == null) throw new IllegalStateException("creds.meJid/meLid invalid");
        SignalProtocolAddress myAddr = new SignalProtocolAddress(myJid.user(), myJid.device());

        byte[] msgPadded = MessageEncoder.encode(message);
        byte[] dsmPadded = null;

        List<BinaryNode> participants = new ArrayList<>();
        Map<SignalProtocolAddress, Integer> typeMap = new HashMap<>();
        List<String> failedRecipients = new ArrayList<>();
        boolean includeDeviceIdentity = false;

        for (String dj : deviceJids) {
            Jid jid = Jid.parse(dj);
            if (jid == null) continue;
            SignalProtocolAddress addr = SessionBootstrap.addressFor(jid);
            if (addr.equals(myAddr)) continue;

            byte[] plaintext;
            if (isOwnIdentity(jid, creds)) {
                if (dsmPadded == null) {
                    dsmPadded = MessageEncoder.encode(
                        MessageEncoder.deviceSent(recipientBareJid, message));
                }
                plaintext = dsmPadded;
            } else {
                plaintext = msgPadded;
            }

            try {
                EncryptedPayload payload = encryptFor(store, jid, plaintext);
                String type = payload.type();
                if ("pkmsg".equals(type)) includeDeviceIdentity = true;
                typeMap.put(addr, "pkmsg".equals(type)
                    ? CiphertextMessage.PREKEY_TYPE : CiphertextMessage.WHISPER_TYPE);

                BinaryNode enc = new BinaryNode("enc",
                    encAttrs(payload), payload.ciphertext());
                BinaryNode to = new BinaryNode("to",
                    Map.of("jid", dj),
                    List.of(enc));
                participants.add(to);
            } catch (UntrustedIdentityException | IllegalArgumentException | IllegalStateException e) {
                failedRecipients.add(dj);
                LOG.warn("Encrypt failed for {}: {}", dj, e.toString());
            }
        }

        if (participants.isEmpty()) {
            throw new IllegalStateException("No recipients could be encrypted for; "
                + "did you bootstrap sessions first?");
        }

        List<BinaryNode> outer = new ArrayList<>();
        outer.add(new BinaryNode("participants", Map.of(), participants));
        if (includeDeviceIdentity && creds.account != null) {

            byte[] deviceIdentity = encodeDeviceIdentityForSend(creds.account);
            outer.add(new BinaryNode("device-identity", Map.of(), deviceIdentity));
        }
        BinaryNode biz = BizNode.buildIfNeeded(message);
        if (biz != null) outer.add(biz);

        Map<String, String> attrs = new HashMap<>();
        attrs.put("to", recipientBareJid);
        attrs.put("id", msgId);
        attrs.put("type", "text");
        if (recipientBareJid.endsWith("@lid")) {
            attrs.put("addressing_mode", "lid");
        }
        BinaryNode stanza = new BinaryNode("message", attrs, outer);

        return new Result(stanza, typeMap, List.copyOf(failedRecipients));
    }

    public static Result buildDualIdentityStanza(JaWaProtocolStore store,
                                                  AuthCreds creds,
                                                  String msgId,
                                                  String recipientBareJid,
                                                  List<String> wireDeviceJids,
                                                  List<String> encryptionDeviceJids,
                                                  Wa.Message message) {
        return buildDualIdentityStanza(store, creds, msgId, recipientBareJid,
            wireDeviceJids, encryptionDeviceJids, message, null);
    }

    public static Result buildDualIdentityStanza(JaWaProtocolStore store,
                                                  AuthCreds creds,
                                                  String msgId,
                                                  String recipientBareJid,
                                                  List<String> wireDeviceJids,
                                                  List<String> encryptionDeviceJids,
                                                  Wa.Message message,
                                                  PrivacyToken privacyToken) {
        return buildDualIdentityStanza(store, creds, msgId, recipientBareJid,
            wireDeviceJids, encryptionDeviceJids, message, privacyToken,
            List.of(), Map.of());
    }

    public static Result buildDualIdentityStanza(JaWaProtocolStore store,
                                                  AuthCreds creds,
                                                  String msgId,
                                                  String recipientBareJid,
                                                  List<String> wireDeviceJids,
                                                  List<String> encryptionDeviceJids,
                                                  Wa.Message message,
                                                  PrivacyToken privacyToken,
                                                  List<BinaryNode> extraNodes,
                                                  Map<String, String> extraAttrs) {
        Objects.requireNonNull(store);
        Objects.requireNonNull(creds);
        Objects.requireNonNull(message);

        Jid myJid = Jid.parse(creds.meJid);
        if (myJid == null) throw new IllegalStateException("creds.meJid invalid");
        SignalProtocolAddress myAddr = new SignalProtocolAddress(myJid.user(), myJid.device());

        String ownLidUser = null;
        if (creds.meLid != null && !creds.meLid.isBlank()) {
            Jid lidJid = Jid.parse(creds.meLid);
            if (lidJid != null) ownLidUser = lidJid.user();
        }

        byte[] msgPadded = MessageEncoder.encode(message);
        byte[] dsmPadded = null;

        List<BinaryNode> participants = new ArrayList<>();
        Map<SignalProtocolAddress, Integer> typeMap = new HashMap<>();
        List<String> failedRecipients = new ArrayList<>();
        boolean includeDeviceIdentity = false;

        for (int i = 0; i < wireDeviceJids.size(); i++) {
            String wireJid = wireDeviceJids.get(i);
            String encJid = (i < encryptionDeviceJids.size()) ? encryptionDeviceJids.get(i) : wireJid;

            Jid wireParsed = Jid.parse(wireJid);
            Jid encParsed = Jid.parse(encJid);
            if (wireParsed == null || encParsed == null) continue;

            SignalProtocolAddress encAddr = SessionBootstrap.addressFor(encParsed);
            if (encAddr.equals(myAddr)) continue;

            if (ownLidUser != null && encParsed.user().equals(ownLidUser)
                    && encParsed.device() == myJid.device()) continue;

            byte[] plaintext;
            boolean isOwnDevice = isOwnIdentity(wireParsed, creds)
                    || isOwnIdentity(encParsed, creds);
            if (isOwnDevice) {
                if (dsmPadded == null) {
                    dsmPadded = MessageEncoder.encode(
                        MessageEncoder.deviceSent(recipientBareJid, message));
                }
                plaintext = dsmPadded;
            } else {
                plaintext = msgPadded;
            }

            try {
                EncryptedPayload payload = encryptFor(store, encParsed, plaintext);
                String type = payload.type();
                if ("pkmsg".equals(type)) includeDeviceIdentity = true;
                typeMap.put(encAddr, "pkmsg".equals(type)
                    ? CiphertextMessage.PREKEY_TYPE : CiphertextMessage.WHISPER_TYPE);

                BinaryNode enc = new BinaryNode("enc",
                    encAttrs(payload), payload.ciphertext());

                BinaryNode to = new BinaryNode("to",
                    Map.of("jid", wireJid),
                    List.of(enc));
                participants.add(to);
            } catch (UntrustedIdentityException | IllegalArgumentException | IllegalStateException e) {
                failedRecipients.add(wireJid);
                LOG.warn("Encrypt failed for {} (enc={}): {}", wireJid, encJid, e.toString());
            }
        }

        if (participants.isEmpty()) {
            throw new IllegalStateException("No recipients could be encrypted for; "
                + "did you bootstrap sessions first?");
        }

        List<BinaryNode> outer = new ArrayList<>();
        outer.add(new BinaryNode("participants", Map.of(), participants));
        if (includeDeviceIdentity && creds.account != null) {
            byte[] deviceIdentity = encodeDeviceIdentityForSend(creds.account);
            outer.add(new BinaryNode("device-identity", Map.of(), deviceIdentity));
        }
        if (privacyToken != null && privacyToken.hasToken()) {
            outer.add(PrivacyTokenStanzas.messageToken(privacyToken));
        }
        BinaryNode biz = BizNode.buildIfNeeded(message);
        if (biz != null) outer.add(biz);
        if (extraNodes != null) outer.addAll(extraNodes);

        Map<String, String> attrs = new HashMap<>();
        attrs.put("to", recipientBareJid);
        attrs.put("id", msgId);
        attrs.put("type", "text");
        if (recipientBareJid.endsWith("@lid")) {
            attrs.put("addressing_mode", "lid");
        }
        if (extraAttrs != null) attrs.putAll(extraAttrs);
        BinaryNode stanza = new BinaryNode("message", attrs, outer);

        return new Result(stanza, typeMap, List.copyOf(failedRecipients));
    }


    /**
     * Re-encrypts one message for the single device that asked for a retry.
     * The stanza carries exactly one bare {@code enc} node (never a
     * participants fan-out as well, which the server rejects with 479),
     * tagged with the retry {@code count}.
     *
     * @param toJid stanza destination: group JID, or the requester device
     * @param requesterDeviceJid device that failed to decrypt
     * @param encryptionJid identity form the Signal session is keyed by
     *        (may differ from the wire form across LID/PN)
     */
    public static Result buildRetryStanza(JaWaProtocolStore store,
                                          AuthCreds creds,
                                          String msgId,
                                          String toJid,
                                          String requesterDeviceJid,
                                          String encryptionJid,
                                          String participantJid,
                                          String recipientJid,
                                          int retryCount,
                                          long timestampSeconds,
                                          Wa.Message message) {
        Objects.requireNonNull(store);
        Objects.requireNonNull(creds);
        Objects.requireNonNull(message);
        Jid encJid = Jid.parse(encryptionJid != null ? encryptionJid : requesterDeviceJid);
        if (encJid == null) {
            throw new IllegalStateException("invalid retry requester JID: " + requesterDeviceJid);
        }
        SignalProtocolAddress addr = SessionBootstrap.addressFor(encJid);
        EncryptedPayload payload;
        try {
            payload = encryptFor(store, encJid, MessageEncoder.encode(message));
        } catch (UntrustedIdentityException e) {
            throw new IllegalStateException("retry encrypt failed for " + requesterDeviceJid, e);
        }
        String type = payload.type();
        Map<String, String> encAttrs = encAttrs(payload);
        encAttrs.put("count", Integer.toString(Math.max(1, retryCount)));
        String mediaType = GroupSender.getMediaTypeFromMessage(message);
        if (mediaType != null && !mediaType.isEmpty()) {
            encAttrs.put("mediatype", mediaType);
        }
        List<BinaryNode> outer = new ArrayList<>();
        outer.add(new BinaryNode("enc", encAttrs, payload.ciphertext()));
        if ("pkmsg".equals(type) && creds.account != null) {
            outer.add(new BinaryNode("device-identity", Map.of(),
                encodeDeviceIdentityForSend(creds.account)));
        }
        BinaryNode biz = BizNode.buildIfNeeded(message);
        if (biz != null) outer.add(biz);

        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", toJid);
        attrs.put("id", msgId);
        attrs.put("type", "text");
        if (timestampSeconds > 0) attrs.put("t", Long.toString(timestampSeconds));
        if (!toJid.endsWith("@g.us")) attrs.put("device_fanout", "false");
        if (participantJid != null && !participantJid.isBlank()) {
            attrs.put("participant", participantJid);
        }
        if (recipientJid != null && !recipientJid.isBlank()) {
            attrs.put("recipient", recipientJid);
        }
        if (toJid.endsWith("@lid")) attrs.put("addressing_mode", "lid");
        BinaryNode stanza = new BinaryNode("message", attrs, outer);
        return new Result(stanza, Map.of(addr, "pkmsg".equals(type)
            ? CiphertextMessage.PREKEY_TYPE : CiphertextMessage.WHISPER_TYPE), List.of());
    }

    /**
     * Builds a peer message to the account's primary device (protocol
     * operations such as placeholder resend requests): one {@code enc} node
     * encrypted for the primary identity, {@code category="peer"}.
     */
    public static Result buildPeerStanza(JaWaProtocolStore store,
                                         AuthCreds creds,
                                         String msgId,
                                         String ownBareJid,
                                         String encryptionJid,
                                         Wa.Message message) {
        Objects.requireNonNull(store);
        Objects.requireNonNull(creds);
        Objects.requireNonNull(message);
        Jid encJid = Jid.parse(encryptionJid != null ? encryptionJid : ownBareJid);
        if (encJid == null) {
            throw new IllegalStateException("invalid own JID: " + ownBareJid);
        }
        SignalProtocolAddress addr = SessionBootstrap.addressFor(encJid);
        CiphertextMessage ct;
        try {
            ct = new SessionCipher(store, addr).encrypt(MessageEncoder.encode(message));
        } catch (UntrustedIdentityException e) {
            throw new IllegalStateException("peer encrypt failed for " + ownBareJid, e);
        }
        String type = ct.getType() == CiphertextMessage.PREKEY_TYPE ? "pkmsg" : "msg";
        List<BinaryNode> outer = new ArrayList<>();
        outer.add(new BinaryNode("meta", Map.of("appdata", "default"), null));
        outer.add(new BinaryNode("enc", Map.of("v", "2", "type", type), ct.serialize()));
        if ("pkmsg".equals(type) && creds.account != null) {
            outer.add(new BinaryNode("device-identity", Map.of(),
                encodeDeviceIdentityForSend(creds.account)));
        }
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", ownBareJid);
        attrs.put("id", msgId);
        attrs.put("type", "text");
        attrs.put("category", "peer");
        BinaryNode stanza = new BinaryNode("message", attrs, outer);
        return new Result(stanza, Map.of(addr, "pkmsg".equals(type)
            ? CiphertextMessage.PREKEY_TYPE : CiphertextMessage.WHISPER_TYPE), List.of());
    }

    public static byte[] encodeDeviceIdentityForSend(byte[] fullAccountBytes) {
        try {
            Wa.ADVSignedDeviceIdentity full = Wa.ADVSignedDeviceIdentity.parseFrom(fullAccountBytes);
            Wa.ADVSignedDeviceIdentity.Builder b = Wa.ADVSignedDeviceIdentity.newBuilder()
                .setDetails(full.getDetails())
                .setAccountSignature(full.getAccountSignature());
            if (full.hasDeviceSignature()) b.setDeviceSignature(full.getDeviceSignature());

            return b.build().toByteArray();
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalStateException("invalid creds.account proto", e);
        }
    }

    public record Result(BinaryNode stanza, Map<SignalProtocolAddress, Integer> ciphertextTypes,
                         List<String> failedRecipients) {
        public Result(BinaryNode stanza, Map<SignalProtocolAddress, Integer> ciphertextTypes) {
            this(stanza, ciphertextTypes, List.of());
        }
    }
}
