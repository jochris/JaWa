package id.jawa.feature.messaging;

import com.google.protobuf.ByteString;
import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.Jid;
import id.jawa.domain.store.InMemorySenderKeyStore;
import id.jawa.feature.signal.JaWaProtocolStore;
import id.jawa.feature.signal.SessionBootstrap;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.whispersystems.libsignal.NoSessionException;
import org.whispersystems.libsignal.SessionCipher;
import org.whispersystems.libsignal.SignalProtocolAddress;
import org.whispersystems.libsignal.UntrustedIdentityException;
import org.whispersystems.libsignal.groups.GroupCipher;
import org.whispersystems.libsignal.groups.GroupSessionBuilder;
import org.whispersystems.libsignal.groups.SenderKeyName;
import org.whispersystems.libsignal.groups.state.SenderKeyStore;
import org.whispersystems.libsignal.protocol.CiphertextMessage;
import org.whispersystems.libsignal.protocol.SenderKeyDistributionMessage;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class GroupSender {

    private static final Logger LOG = LoggerFactory.getLogger(GroupSender.class);

    private GroupSender() {}

    public record Result(BinaryNode stanza,
                         Map<SignalProtocolAddress, Integer> ciphertextTypes,
                         int skdmRecipients,
                         String phash,
                         List<String> failedSkdmRecipients) {
        public Result(BinaryNode stanza,
                      Map<SignalProtocolAddress, Integer> ciphertextTypes,
                      int skdmRecipients, String phash) {
            this(stanza, ciphertextTypes, skdmRecipients, phash, List.of());
        }
    }

    /**
     * Returns a copy of {@code message} carrying a fresh sender-key
     * distribution message for {@code groupJid}. Used when answering a
     * group retry receipt: the requesting device missed (or could not use)
     * the original sender key, so the resend embeds current key material
     * alongside the original content.
     */
    public static Wa.Message withFreshSenderKeyDistribution(
            SenderKeyStore senderKeyStore, AuthCreds creds, String groupJid,
            boolean lidAddressing, Wa.Message message) {
        Objects.requireNonNull(senderKeyStore);
        Objects.requireNonNull(message);
        Jid myJid = Jid.parse(lidAddressing && creds.meLid != null && !creds.meLid.isEmpty()
            ? creds.meLid : creds.meJid);
        if (myJid == null) throw new IllegalStateException("creds.meJid/meLid invalid");
        SignalProtocolAddress myAddr = new SignalProtocolAddress(myJid.user(), myJid.device());
        SenderKeyName senderKeyName = new SenderKeyName(groupJid, myAddr);
        SenderKeyDistributionMessage skdm =
            new GroupSessionBuilder(senderKeyStore).create(senderKeyName);
        return message.toBuilder()
            .setSenderKeyDistributionMessage(Wa.Message.SenderKeyDistributionMessage.newBuilder()
                .setGroupId(groupJid)
                .setAxolotlSenderKeyDistributionMessage(ByteString.copyFrom(skdm.serialize()))
                .build())
            .build();
    }

    public static void rotateOwnSenderKey(InMemorySenderKeyStore senderKeyStore,
                                          AuthCreds creds, String groupJid) {
        if (senderKeyStore == null || creds == null || groupJid == null) return;
        for (String own : new String[]{creds.meJid, creds.meLid}) {
            Jid jid = Jid.parse(own);
            if (jid == null) continue;
            senderKeyStore.delete(new SenderKeyName(groupJid,
                new SignalProtocolAddress(jid.user(), jid.device())));
        }
    }

    static String participantDigest(List<String> eligible) {
        List<String> sorted = new ArrayList<>(eligible);
        Collections.sort(sorted);
        try {
            return Base64.getEncoder().encodeToString(MessageDigest
                .getInstance("SHA-256")
                .digest(String.join("\n", sorted).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String computeParticipantListHash(List<String> participantDeviceJids) {
        if (participantDeviceJids == null || participantDeviceJids.isEmpty()) {
            return "";
        }
        List<String> sorted = new ArrayList<>(participantDeviceJids);
        Collections.sort(sorted);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(String.join("", sorted).getBytes(StandardCharsets.UTF_8));
            byte[] prefix = Arrays.copyOfRange(hash, 0, 6);
            return "2:" + Base64.getUrlEncoder().withoutPadding().encodeToString(prefix);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Result buildStanza(JaWaProtocolStore protocolStore,
                                     SenderKeyStore senderKeyStore,
                                     AuthCreds creds,
                                     String msgId,
                                     String groupJid,
                                     List<String> participantDeviceJids,
                                     Wa.Message message) {
        return buildStanza(protocolStore, senderKeyStore, creds, msgId,
            groupJid, participantDeviceJids, message, List.of());
    }

    /** Group stanza with extra outer nodes (bot sidecar, reporting). */
    public static Result buildStanza(JaWaProtocolStore protocolStore,
                                     SenderKeyStore senderKeyStore,
                                     AuthCreds creds,
                                     String msgId,
                                     String groupJid,
                                     List<String> participantDeviceJids,
                                     Wa.Message message,
                                     List<BinaryNode> extraNodes) {
        return buildStanza(protocolStore, senderKeyStore, creds, msgId,
            groupJid, participantDeviceJids, message, extraNodes, Map.of());
    }

    /** Sender-key stanza with extra outer nodes and stanza attributes. */
    public static Result buildStanza(JaWaProtocolStore protocolStore,
                                     SenderKeyStore senderKeyStore,
                                     AuthCreds creds,
                                     String msgId,
                                     String groupJid,
                                     List<String> participantDeviceJids,
                                     Wa.Message message,
                                     List<BinaryNode> extraNodes,
                                     Map<String, String> extraAttrs) {
        Objects.requireNonNull(protocolStore);
        Objects.requireNonNull(senderKeyStore);
        Objects.requireNonNull(message);

        boolean useLid = false;
        if (creds.meLid != null && !creds.meLid.isEmpty()) {
            for (String dj : participantDeviceJids) {
                if (dj.endsWith("@lid")) {
                    useLid = true;
                    break;
                }
            }
        }
        Jid myJid = Jid.parse(useLid ? creds.meLid : creds.meJid);
        if (myJid == null) throw new IllegalStateException("creds.meJid/meLid invalid");
        SignalProtocolAddress myAddr = new SignalProtocolAddress(myJid.user(), myJid.device());

        SenderKeyName senderKeyName = new SenderKeyName(groupJid, myAddr);
        List<String> eligible = new ArrayList<>();
        for (String dj : participantDeviceJids) {
            Jid jid = Jid.parse(dj);
            if (jid == null) continue;
            SignalProtocolAddress addr = SessionBootstrap.addressFor(jid);
            if (addr.equals(myAddr)) continue;
            if (MessageSender.isOwnIdentity(jid, creds)
                    && jid.device() == myJid.device()) continue;
            if (!eligible.contains(dj)) eligible.add(dj);
        }
        if (eligible.isEmpty()) {
            throw new IllegalStateException("no eligible participant devices");
        }
        String digest = participantDigest(eligible);
        if (senderKeyStore instanceof InMemorySenderKeyStore store) {
            String known = store.participantDigest(senderKeyName);
            if ((known == null && !store.isEmpty(senderKeyName))
                    || (known != null && !known.equals(digest))) {
                store.delete(senderKeyName);
            }
        }
        GroupSessionBuilder builder = new GroupSessionBuilder(senderKeyStore);
        SenderKeyDistributionMessage skdm = builder.create(senderKeyName);
        byte[] axoBytes = skdm.serialize();

        byte[] textPadded = MessageEncoder.encode(message);
        byte[] skmsgCiphertext;
        try {
            skmsgCiphertext = new GroupCipher(senderKeyStore, senderKeyName).encrypt(textPadded);
        } catch (NoSessionException e) {
            throw new IllegalStateException("group cipher encrypt failed", e);
        }

        Wa.Message skdmMessage = Wa.Message.newBuilder()
            .setSenderKeyDistributionMessage(Wa.Message.SenderKeyDistributionMessage.newBuilder()
                .setGroupId(groupJid)
                .setAxolotlSenderKeyDistributionMessage(ByteString.copyFrom(axoBytes))
                .build())
            .build();
        byte[] skdmPadded = MessageEncoder.encode(skdmMessage);

        List<BinaryNode> participants = new ArrayList<>();
        Map<SignalProtocolAddress, Integer> typeMap = new HashMap<>();
        List<String> failedSkdmRecipients = new ArrayList<>();
        boolean includeDeviceIdentity = false;

        for (String dj : eligible) {
            Jid jid = Jid.parse(dj);
            SignalProtocolAddress addr = SessionBootstrap.addressFor(jid);

            try {
                SessionCipher cipher = new SessionCipher(protocolStore, addr);
                CiphertextMessage ct = cipher.encrypt(skdmPadded);
                String type = ct.getType() == CiphertextMessage.PREKEY_TYPE ? "pkmsg" : "msg";
                if ("pkmsg".equals(type)) includeDeviceIdentity = true;
                typeMap.put(addr, ct.getType());

                BinaryNode enc = new BinaryNode("enc",
                    Map.of("v", "2", "type", type),
                    ct.serialize());
                BinaryNode to = new BinaryNode("to",
                    Map.of("jid", dj),
                    List.of(enc));
                participants.add(to);
            } catch (UntrustedIdentityException | IllegalStateException | IllegalArgumentException e) {
                failedSkdmRecipients.add(dj);
                LOG.warn("SKDM encrypt failed for {}: {}", dj, e.toString());
            }
        }

        if (participants.isEmpty() && !failedSkdmRecipients.isEmpty()) {
            throw new IllegalStateException(
                "SKDM could not be encrypted for any participant device");
        }
        if (senderKeyStore instanceof InMemorySenderKeyStore store) {
            store.participantDigest(senderKeyName, digest);
        }
        String mediaType = getMediaTypeFromMessage(message);
        Map<String, String> encAttrs = new LinkedHashMap<>();
        encAttrs.put("v", "2");
        encAttrs.put("type", "skmsg");
        if (mediaType != null && !mediaType.isEmpty()) {
            encAttrs.put("mediatype", mediaType);
        }
        // whatsmeow parity: reactions and poll updates hide decrypt
        // failures instead of showing a placeholder.
        if ("reaction".equals(stanzaType(message))
                || message.hasPollUpdateMessage()) {
            encAttrs.put("decrypt-fail", "hide");
        }
        BinaryNode skmsgEnc = new BinaryNode("enc", encAttrs, skmsgCiphertext);

        List<BinaryNode> outer = new ArrayList<>();
        if (!participants.isEmpty()) {
            outer.add(new BinaryNode("participants", Map.of(), participants));
        }
        outer.add(skmsgEnc);
        if (includeDeviceIdentity && creds.account != null) {
            byte[] deviceIdentity = MessageSender.encodeDeviceIdentityForSend(creds.account);
            outer.add(new BinaryNode("device-identity", Map.of(), deviceIdentity));
        }
        BinaryNode biz = BizNode.buildIfNeeded(message);
        if (biz != null) outer.add(biz);
        if (extraNodes != null) outer.addAll(extraNodes);

        String phash = computeParticipantListHash(participantDeviceJids);
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", groupJid);
        attrs.put("id", msgId);
        attrs.put("type", stanzaType(message));
        if (extraAttrs != null) attrs.putAll(extraAttrs);
        if (!phash.isEmpty()) {
            attrs.put("phash", phash);
        }
        BinaryNode stanza = new BinaryNode("message", attrs, outer);

        return new Result(stanza, typeMap, participants.size(), phash,
            List.copyOf(failedSkdmRecipients));
    }

    public static String stanzaType(Wa.Message msg) {
        if (msg == null) return "text";
        Wa.Message inner = msg;
        if (inner.hasGroupStatusMessageV2() && inner.getGroupStatusMessageV2().hasMessage()) {
            inner = inner.getGroupStatusMessageV2().getMessage();
        } else if (inner.hasGroupStatusMessage() && inner.getGroupStatusMessage().hasMessage()) {
            inner = inner.getGroupStatusMessage().getMessage();
        } else if (inner.hasStatusMentionMessage() && inner.getStatusMentionMessage().hasMessage()) {
            inner = inner.getStatusMentionMessage().getMessage();
        } else if (inner.hasGroupStatusMentionMessage()
                && inner.getGroupStatusMentionMessage().hasMessage()) {
            inner = inner.getGroupStatusMentionMessage().getMessage();
        }
        if (inner.hasReactionMessage() || inner.hasEncReactionMessage()) return "reaction";
        if (getMediaTypeFromMessage(inner) != null) return "media";
        return "text";
    }

    public static String getMediaTypeFromMessage(Wa.Message msg) {
        if (msg == null) return null;
        if (msg.hasGroupStatusMessageV2() && msg.getGroupStatusMessageV2().hasMessage()) {
            return getMediaTypeFromMessage(msg.getGroupStatusMessageV2().getMessage());
        }
        if (msg.hasGroupStatusMessage() && msg.getGroupStatusMessage().hasMessage()) {
            return getMediaTypeFromMessage(msg.getGroupStatusMessage().getMessage());
        }
        if (msg.hasViewOnceMessage()) {
            return getMediaTypeFromMessage(msg.getViewOnceMessage().getMessage());
        }
        if (msg.hasViewOnceMessageV2()) {
            return getMediaTypeFromMessage(msg.getViewOnceMessageV2().getMessage());
        }
        if (msg.hasViewOnceMessageV2Extension()) {
            return getMediaTypeFromMessage(msg.getViewOnceMessageV2Extension().getMessage());
        }
        if (msg.hasDocumentWithCaptionMessage()) {
            return getMediaTypeFromMessage(msg.getDocumentWithCaptionMessage().getMessage());
        }
        if (msg.hasAssociatedChildMessage()) {
            return getMediaTypeFromMessage(msg.getAssociatedChildMessage().getMessage());
        }
        if (msg.hasAudioStickerMessage()) return "sticker";
        if (msg.hasAudioStickerPackMessage()) return "sticker_pack";
        if (msg.hasAlbumMessage()) return "collection";
        if (msg.hasStickerPackMessage()) return "sticker_pack";
        if (msg.hasPtvMessage()) return "ptv";
        if (msg.hasImageMessage()) return "image";
        if (msg.hasVideoMessage()) {
            return msg.getVideoMessage().getGifPlayback() ? "gif" : "video";
        }
        if (msg.hasAudioMessage()) {
            return msg.getAudioMessage().getPtt() ? "ptt" : "audio";
        }
        if (msg.hasDocumentMessage()) return "document";
        if (msg.hasStickerMessage()) return "sticker";
        if (msg.hasContactMessage()) return "vcard";
        if (msg.hasContactsArrayMessage()) return "contact_array";
        if (msg.hasListMessage()) return "list";
        if (msg.hasListResponseMessage()) return "list_response";
        if (msg.hasButtonsResponseMessage()) return "buttons_response";
        if (msg.hasOrderMessage()) return "order";
        if (msg.hasExtendedTextMessage() && msg.getExtendedTextMessage().hasTitle()) return "url";
        return null;
    }
}
