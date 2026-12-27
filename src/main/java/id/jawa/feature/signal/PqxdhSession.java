package id.jawa.feature.signal;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.Jid;
import id.jawa.domain.model.KyberPreKey;
import id.jawa.domain.store.FileSessionStorage;
import id.jawa.proto.Wa;
import id.jawa.protocol.crypto.AesCbc;
import id.jawa.protocol.crypto.Bytes;
import id.jawa.protocol.crypto.Curve25519;
import id.jawa.protocol.crypto.Hkdf;
import id.jawa.protocol.crypto.HmacSha256;
import id.jawa.protocol.crypto.KeyPair25519;
import org.whispersystems.libsignal.SignalProtocolAddress;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.IntFunction;

public final class PqxdhSession {

    public static final int VERSION = 4;
    private static final byte VERSION_BYTE = 0x44;
    private static final byte[] PREFIX = new byte[32];
    private static final byte[] INFO = "WhisperText_X25519_SHA-256_CRYSTALS-KYBER-1024"
        .getBytes(StandardCharsets.UTF_8);
    private static final byte[] RATCHET_INFO = "WhisperRatchet".getBytes(StandardCharsets.UTF_8);
    private static final byte[] MESSAGE_KEYS_INFO = "WhisperMessageKeys"
        .getBytes(StandardCharsets.UTF_8);

    static {
        Arrays.fill(PREFIX, (byte) 0xff);
    }

    private PqxdhSession() {}

    public record RemoteBundle(int registrationId, byte[] identityKey,
                               int signedPreKeyId, byte[] signedPreKey,
                               byte[] signedPreKeySignature,
                               Integer oneTimePreKeyId, byte[] oneTimePreKey,
                               int kyberPreKeyId, byte[] kyberPreKey,
                               byte[] kyberPreKeySignature) {}

    public record Encrypted(String type, byte[] ciphertext) {}

    public static SignalProtocolAddress addressFor(Jid jid) {
        return new SignalProtocolAddress("pq:" + jid.user(), jid.device());
    }

    public static boolean hasSession(FileSessionStorage storage, Jid jid) {
        return storage != null && storage.contains(addressFor(jid));
    }

    public static void installOutgoing(FileSessionStorage storage, AuthCreds creds,
                                       Jid jid, RemoteBundle bundle) {
        Objects.requireNonNull(storage, "storage");
        Objects.requireNonNull(creds, "creds");
        Objects.requireNonNull(bundle, "bundle");
        if (!Curve25519.verify(bundle.identityKey(),
                Curve25519.prependType(bundle.signedPreKey()),
                bundle.signedPreKeySignature())) {
            throw new IllegalArgumentException("signed pre-key signature invalid");
        }
        if (!Curve25519.verify(bundle.identityKey(), bundle.kyberPreKey(),
                bundle.kyberPreKeySignature())) {
            throw new IllegalArgumentException("Kyber pre-key signature invalid");
        }
        KeyPair25519 base = Curve25519.generateKeyPair();
        MlKem1024.Encapsulation kem = MlKem1024.encapsulate(bundle.kyberPreKey());
        byte[] secret = Bytes.concat(PREFIX,
            Curve25519.sharedKey(creds.signedIdentityKey.privateKey(), bundle.signedPreKey()),
            Curve25519.sharedKey(base.privateKey(), bundle.identityKey()),
            Curve25519.sharedKey(base.privateKey(), bundle.signedPreKey()),
            bundle.oneTimePreKey() == null ? null
                : Curve25519.sharedKey(base.privateKey(), bundle.oneTimePreKey()),
            kem.sharedSecret());
        byte[] derived = Hkdf.derive(secret, null, INFO, 64);
        byte[] rootKey = Bytes.slice(derived, 0, 32);
        byte[] chainKey = Bytes.slice(derived, 32, 64);
        KeyPair25519 sendRatchet = Curve25519.generateKeyPair();
        byte[][] ratchet = calculateRatchet(rootKey, sendRatchet, bundle.signedPreKey());

        Wa.SessionStructure.Builder session = Wa.SessionStructure.newBuilder()
            .setSessionVersion(VERSION)
            .setLocalIdentityPublic(ByteString.copyFrom(
                Curve25519.prependType(creds.signedIdentityKey.publicKey())))
            .setRemoteIdentityPublic(ByteString.copyFrom(
                Curve25519.prependType(bundle.identityKey())))
            .setRootKey(ByteString.copyFrom(ratchet[0]))
            .setPreviousCounter(0)
            .setSenderChain(chain(sendRatchet, 0, ratchet[1]))
            .addReceiverChains(recvChain(bundle.signedPreKey(), 0, chainKey))
            .setRemoteRegistrationId(bundle.registrationId())
            .setLocalRegistrationId(creds.registrationId)
            .setAliceBaseKey(ByteString.copyFrom(Curve25519.prependType(base.publicKey())));
        Wa.SessionStructure.PendingPreKey.Builder pending =
            Wa.SessionStructure.PendingPreKey.newBuilder()
                .setSignedPreKeyId(bundle.signedPreKeyId())
                .setBaseKey(ByteString.copyFrom(Curve25519.prependType(base.publicKey())))
                .setTimestamp(System.currentTimeMillis() / 1000L);
        if (bundle.oneTimePreKeyId() != null) {
            pending.setPreKeyId(bundle.oneTimePreKeyId());
        }
        session.setPendingPreKey(pending);
        session.setPendingKyberPreKey(Wa.SessionStructure.PendingKyberPreKey.newBuilder()
            .setPreKeyId(bundle.kyberPreKeyId())
            .setCiphertext(ByteString.copyFrom(kem.ciphertext())));
        Wa.RecordStructure record = Wa.RecordStructure.newBuilder()
            .setCurrentSession(session)
            .build();
        storage.putBytes(addressFor(jid), record.toByteArray());
    }

    public static Encrypted encrypt(FileSessionStorage storage, Jid jid, byte[] plaintext) {
        SignalProtocolAddress address = addressFor(jid);
        Wa.RecordStructure record = loadRecord(storage, address);
        Wa.SessionStructure session = record.getCurrentSession();
        Wa.SessionStructure.Chain sender = session.getSenderChain();
        int index = sender.getChainKey().getIndex();
        MessageKeys keys = deriveMessageKeys(sender.getChainKey().getKey().toByteArray());
        byte[] ciphertext = AesCbc.encrypt(keys.cipherKey(), keys.iv(), plaintext);
        byte[] signalPayload = Wa.SignalMessage.newBuilder()
            .setRatchetKey(sender.getSenderRatchetKey())
            .setCounter(index)
            .setPreviousCounter(session.getPreviousCounter())
            .setCiphertext(ByteString.copyFrom(ciphertext))
            .build().toByteArray();
        byte[] versioned = Bytes.concat(new byte[] {VERSION_BYTE}, signalPayload);
        byte[] mac = HmacSha256.sign(keys.macKey(),
            session.getLocalIdentityPublic().toByteArray(),
            session.getRemoteIdentityPublic().toByteArray(), versioned);
        byte[] signalMessage = Bytes.concat(versioned, Bytes.slice(mac, 0, 8));

        Wa.SessionStructure.Builder updated = session.toBuilder()
            .setSenderChain(sender.toBuilder()
                .setChainKey(Wa.SessionStructure.Chain.ChainKey.newBuilder()
                    .setIndex(index + 1)
                    .setKey(ByteString.copyFrom(keys.nextChainKey()))));
        storage.putBytes(address, record.toBuilder()
            .setCurrentSession(updated).build().toByteArray());

        if (!session.hasPendingPreKey()) {
            return new Encrypted("msg", signalMessage);
        }
        Wa.PreKeySignalMessage.Builder preKey = Wa.PreKeySignalMessage.newBuilder()
            .setRegistrationId(session.getLocalRegistrationId())
            .setSignedPreKeyId(session.getPendingPreKey().getSignedPreKeyId())
            .setBaseKey(session.getPendingPreKey().getBaseKey())
            .setIdentityKey(session.getLocalIdentityPublic())
            .setMessage(ByteString.copyFrom(signalMessage));
        if (session.getPendingPreKey().hasPreKeyId()) {
            preKey.setPreKeyId(session.getPendingPreKey().getPreKeyId());
        }
        if (session.hasPendingKyberPreKey()) {
            preKey.setKyberPreKeyId(session.getPendingKyberPreKey().getPreKeyId())
                .setKyberCiphertext(session.getPendingKyberPreKey().getCiphertext());
        }
        return new Encrypted("pkmsg",
            Bytes.concat(new byte[] {VERSION_BYTE}, preKey.build().toByteArray()));
    }

    public static byte[] decrypt(FileSessionStorage storage, AuthCreds creds,
                                 KyberPreKeyStore kyberStore,
                                 IntFunction<KeyPair25519> oneTimePreKeys,
                                 Jid jid, String type, byte[] ciphertext) {
        SignalProtocolAddress address = addressFor(jid);
        if ("pkmsg".equals(type)) {
            return decryptPreKey(storage, creds, kyberStore, oneTimePreKeys,
                address, ciphertext);
        }
        Wa.RecordStructure record = loadRecord(storage, address);
        try {
            DecryptResult result = decryptFromSession(record.getCurrentSession(), ciphertext);
            storage.putBytes(address, record.toBuilder()
                .setCurrentSession(result.session()).build().toByteArray());
            return result.plaintext();
        } catch (IllegalArgumentException currentError) {
            for (int i = 0; i < record.getPreviousSessionsCount(); i++) {
                try {
                    DecryptResult result = decryptFromSession(
                        record.getPreviousSessions(i), ciphertext);
                    Wa.RecordStructure.Builder updated = Wa.RecordStructure.newBuilder()
                        .setCurrentSession(result.session())
                        .addPreviousSessions(record.getCurrentSession());
                    for (int j = 0; j < record.getPreviousSessionsCount(); j++) {
                        if (j != i) updated.addPreviousSessions(record.getPreviousSessions(j));
                    }
                    storage.putBytes(address, updated.build().toByteArray());
                    return result.plaintext();
                } catch (IllegalArgumentException ignored) {
                }
            }
            throw currentError;
        }
    }

    private static byte[] decryptPreKey(FileSessionStorage storage, AuthCreds creds,
                                        KyberPreKeyStore kyberStore,
                                        IntFunction<KeyPair25519> oneTimePreKeys,
                                        SignalProtocolAddress address, byte[] ciphertext) {
        if (ciphertext == null || ciphertext.length < 2
                || (ciphertext[0] & 0xff) != VERSION_BYTE) {
            throw new IllegalArgumentException("not a version 4 pre-key message");
        }
        Wa.PreKeySignalMessage preKey;
        try {
            preKey = Wa.PreKeySignalMessage.parseFrom(
                Bytes.slice(ciphertext, 1, ciphertext.length));
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalArgumentException("invalid pre-key message", e);
        }
        byte[] existing = storage.getBytes(address);
        if (existing != null && existing.length > 0) {
            Wa.RecordStructure record = parseRecord(existing);
            if (matchesBaseKey(record.getCurrentSession(), preKey.getBaseKey().toByteArray())) {
                DecryptResult result = decryptFromSession(record.getCurrentSession(),
                    preKey.getMessage().toByteArray());
                storage.putBytes(address, record.toBuilder()
                    .setCurrentSession(result.session()).build().toByteArray());
                return result.plaintext();
            }
            for (int i = 0; i < record.getPreviousSessionsCount(); i++) {
                if (matchesBaseKey(record.getPreviousSessions(i),
                        preKey.getBaseKey().toByteArray())) {
                    DecryptResult result = decryptFromSession(record.getPreviousSessions(i),
                        preKey.getMessage().toByteArray());
                    Wa.RecordStructure.Builder updated = Wa.RecordStructure.newBuilder()
                        .setCurrentSession(result.session())
                        .addPreviousSessions(record.getCurrentSession());
                    for (int j = 0; j < record.getPreviousSessionsCount(); j++) {
                        if (j != i) updated.addPreviousSessions(record.getPreviousSessions(j));
                    }
                    storage.putBytes(address, updated.build().toByteArray());
                    return result.plaintext();
                }
            }
        }
        if (!preKey.hasKyberPreKeyId() || !preKey.hasKyberCiphertext()) {
            throw new IllegalArgumentException("pre-key message has no Kyber payload");
        }
        if (creds.signedPreKey == null
                || creds.signedPreKey.keyId() != preKey.getSignedPreKeyId()) {
            throw new IllegalArgumentException(
                "signed pre-key " + preKey.getSignedPreKeyId() + " not found");
        }
        KyberPreKey kyber = kyberStore == null ? null : kyberStore.get(preKey.getKyberPreKeyId());
        if (kyber == null) {
            throw new IllegalArgumentException(
                "Kyber pre-key " + preKey.getKyberPreKeyId() + " not found");
        }
        KeyPair25519 oneTime = null;
        if (preKey.hasPreKeyId()) {
            oneTime = oneTimePreKeys == null ? null : oneTimePreKeys.apply(preKey.getPreKeyId());
            if (oneTime == null) {
                throw new IllegalArgumentException("pre-key " + preKey.getPreKeyId() + " not found");
            }
        }
        byte[] remoteIdentity = Curve25519.stripType(preKey.getIdentityKey().toByteArray());
        byte[] baseKey = Curve25519.stripType(preKey.getBaseKey().toByteArray());
        byte[] pqSecret = MlKem1024.decapsulate(kyber.privateKey(),
            preKey.getKyberCiphertext().toByteArray());
        byte[] secret = Bytes.concat(PREFIX,
            Curve25519.sharedKey(creds.signedPreKey.keyPair().privateKey(), remoteIdentity),
            Curve25519.sharedKey(creds.signedIdentityKey.privateKey(), baseKey),
            Curve25519.sharedKey(creds.signedPreKey.keyPair().privateKey(), baseKey),
            oneTime == null ? null : Curve25519.sharedKey(oneTime.privateKey(), baseKey),
            pqSecret);
        byte[] derived = Hkdf.derive(secret, null, INFO, 64);
        Wa.SessionStructure session = Wa.SessionStructure.newBuilder()
            .setSessionVersion(VERSION)
            .setLocalIdentityPublic(ByteString.copyFrom(
                Curve25519.prependType(creds.signedIdentityKey.publicKey())))
            .setRemoteIdentityPublic(preKey.getIdentityKey())
            .setRootKey(ByteString.copyFrom(Bytes.slice(derived, 0, 32)))
            .setPreviousCounter(0)
            .setSenderChain(chain(creds.signedPreKey.keyPair(), 0,
                Bytes.slice(derived, 32, 64)))
            .setRemoteRegistrationId(preKey.getRegistrationId())
            .setLocalRegistrationId(creds.registrationId)
            .setAliceBaseKey(preKey.getBaseKey())
            .build();
        DecryptResult result = decryptFromSession(session, preKey.getMessage().toByteArray());
        Wa.RecordStructure.Builder record = Wa.RecordStructure.newBuilder()
            .setCurrentSession(result.session());
        if (existing != null && existing.length > 0) {
            Wa.RecordStructure old = parseRecord(existing);
            record.addPreviousSessions(old.getCurrentSession());
            for (int i = 0; i < Math.min(39, old.getPreviousSessionsCount()); i++) {
                record.addPreviousSessions(old.getPreviousSessions(i));
            }
        }
        storage.putBytes(address, record.build().toByteArray());
        kyberStore.consume(kyber.keyId());
        return result.plaintext();
    }

    private record DecryptResult(Wa.SessionStructure session, byte[] plaintext) {}

    private record MessageKeys(byte[] nextChainKey, byte[] cipherKey, byte[] macKey, byte[] iv) {}

    private static DecryptResult decryptFromSession(Wa.SessionStructure session,
                                                    byte[] signalMessage) {
        if (signalMessage == null || signalMessage.length < 9
                || (signalMessage[0] & 0xff) != VERSION_BYTE) {
            throw new IllegalArgumentException("not a version 4 signal message");
        }
        Wa.SignalMessage parsed;
        try {
            parsed = Wa.SignalMessage.parseFrom(
                Bytes.slice(signalMessage, 1, signalMessage.length - 8));
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalArgumentException("invalid signal message", e);
        }
        Wa.SessionStructure.Builder updated = session.toBuilder();
        int chainIndex = -1;
        for (int i = 0; i < session.getReceiverChainsCount(); i++) {
            if (session.getReceiverChains(i).getSenderRatchetKey()
                    .equals(parsed.getRatchetKey())) {
                chainIndex = i;
                break;
            }
        }
        SelectedKey selected;
        if (chainIndex < 0) {
            KeyPair25519 sendRatchetPrivate = new KeyPair25519(
                session.getSenderChain().getSenderRatchetKeyPrivate().toByteArray(),
                Curve25519.stripType(
                    session.getSenderChain().getSenderRatchetKey().toByteArray()));
            byte[][] recvRatchet = calculateRatchet(session.getRootKey().toByteArray(),
                sendRatchetPrivate,
                Curve25519.stripType(parsed.getRatchetKey().toByteArray()));
            Wa.SessionStructure.Chain fresh = recvChain(
                Curve25519.stripType(parsed.getRatchetKey().toByteArray()), 0, recvRatchet[1]);
            selected = selectMessageKey(fresh, parsed.getCounter());
            KeyPair25519 newSendRatchet = Curve25519.generateKeyPair();
            byte[][] sendRatchet = calculateRatchet(recvRatchet[0], newSendRatchet,
                Curve25519.stripType(parsed.getRatchetKey().toByteArray()));
            List<Wa.SessionStructure.Chain> chains = new ArrayList<>(
                session.getReceiverChainsList());
            while (chains.size() > 4) chains.remove(0);
            chains.add(selected.chain());
            updated.clearReceiverChains().addAllReceiverChains(chains)
                .setRootKey(ByteString.copyFrom(sendRatchet[0]))
                .setSenderChain(chain(newSendRatchet, 0, sendRatchet[1]))
                .setPreviousCounter(Math.max(
                    session.getSenderChain().getChainKey().getIndex() - 1, 0))
                .clearPendingPreKey()
                .clearPendingKyberPreKey();
        } else {
            selected = selectMessageKey(session.getReceiverChains(chainIndex),
                parsed.getCounter());
            updated.setReceiverChains(chainIndex, selected.chain());
        }
        byte[] versioned = Bytes.slice(signalMessage, 0, signalMessage.length - 8);
        byte[] expectedMac = HmacSha256.sign(selected.keys().macKey(),
            session.getRemoteIdentityPublic().toByteArray(),
            session.getLocalIdentityPublic().toByteArray(), versioned);
        byte[] receivedMac = Bytes.slice(signalMessage,
            signalMessage.length - 8, signalMessage.length);
        if (!MessageDigest.isEqual(Bytes.slice(expectedMac, 0, 8), receivedMac)) {
            throw new IllegalArgumentException("invalid message mac");
        }
        byte[] plaintext = AesCbc.decrypt(selected.keys().cipherKey(), selected.keys().iv(),
            parsed.getCiphertext().toByteArray());
        return new DecryptResult(updated.build(), plaintext);
    }

    private record SelectedKey(Wa.SessionStructure.Chain chain, MessageKeys keys) {}

    private static SelectedKey selectMessageKey(Wa.SessionStructure.Chain chain, int counter) {
        int nextIndex = chain.getChainKey().getIndex();
        int delta = counter - nextIndex;
        if (delta > 2000) throw new IllegalArgumentException("message too far in future");
        Wa.SessionStructure.Chain.Builder updated = chain.toBuilder();
        if (delta < 0) {
            for (int i = 0; i < chain.getMessageKeysCount(); i++) {
                Wa.SessionStructure.Chain.MessageKey stored = chain.getMessageKeys(i);
                if (stored.getIndex() == counter) {
                    updated.removeMessageKeys(i);
                    return new SelectedKey(updated.build(), new MessageKeys(null,
                        stored.getCipherKey().toByteArray(), stored.getMacKey().toByteArray(),
                        stored.getIv().toByteArray()));
                }
            }
            throw new IllegalArgumentException("duplicate message");
        }
        byte[] chainKey = chain.getChainKey().getKey().toByteArray();
        MessageKeys current = null;
        List<Wa.SessionStructure.Chain.MessageKey> unused =
            new ArrayList<>(chain.getMessageKeysList());
        for (int i = nextIndex; i <= counter; i++) {
            if (current != null && unused.size() < 2000) {
                unused.add(Wa.SessionStructure.Chain.MessageKey.newBuilder()
                    .setIndex(i - 1)
                    .setCipherKey(ByteString.copyFrom(current.cipherKey()))
                    .setMacKey(ByteString.copyFrom(current.macKey()))
                    .setIv(ByteString.copyFrom(current.iv()))
                    .build());
            }
            current = deriveMessageKeys(chainKey);
            chainKey = current.nextChainKey();
        }
        updated.clearMessageKeys().addAllMessageKeys(unused)
            .setChainKey(Wa.SessionStructure.Chain.ChainKey.newBuilder()
                .setIndex(counter + 1)
                .setKey(ByteString.copyFrom(chainKey)));
        return new SelectedKey(updated.build(), current);
    }

    private static MessageKeys deriveMessageKeys(byte[] chainKey) {
        byte[] nextChainKey = HmacSha256.sign(chainKey, new byte[] {2});
        byte[] input = HmacSha256.sign(chainKey, new byte[] {1});
        byte[] expanded = Hkdf.derive(input, null, MESSAGE_KEYS_INFO, 80);
        return new MessageKeys(nextChainKey, Bytes.slice(expanded, 0, 32),
            Bytes.slice(expanded, 32, 64), Bytes.slice(expanded, 64, 80));
    }

    private static byte[][] calculateRatchet(byte[] rootKey, KeyPair25519 localRatchet,
                                             byte[] remoteRatchetPublicKey) {
        byte[] shared = Curve25519.sharedKey(localRatchet.privateKey(), remoteRatchetPublicKey);
        byte[] derived = Hkdf.derive(shared, rootKey, RATCHET_INFO, 64);
        return new byte[][] {Bytes.slice(derived, 0, 32), Bytes.slice(derived, 32, 64)};
    }

    private static Wa.SessionStructure.Chain chain(KeyPair25519 ratchet, int index,
                                                   byte[] chainKey) {
        return Wa.SessionStructure.Chain.newBuilder()
            .setSenderRatchetKey(ByteString.copyFrom(
                Curve25519.prependType(ratchet.publicKey())))
            .setSenderRatchetKeyPrivate(ByteString.copyFrom(ratchet.privateKey()))
            .setChainKey(Wa.SessionStructure.Chain.ChainKey.newBuilder()
                .setIndex(index)
                .setKey(ByteString.copyFrom(chainKey)))
            .build();
    }

    private static Wa.SessionStructure.Chain recvChain(byte[] ratchetPublicKey, int index,
                                                       byte[] chainKey) {
        return Wa.SessionStructure.Chain.newBuilder()
            .setSenderRatchetKey(ByteString.copyFrom(
                Curve25519.prependType(ratchetPublicKey)))
            .setChainKey(Wa.SessionStructure.Chain.ChainKey.newBuilder()
                .setIndex(index)
                .setKey(ByteString.copyFrom(chainKey)))
            .build();
    }

    private static boolean matchesBaseKey(Wa.SessionStructure session, byte[] baseKey) {
        return session.hasAliceBaseKey()
            && MessageDigest.isEqual(session.getAliceBaseKey().toByteArray(), baseKey);
    }

    private static Wa.RecordStructure loadRecord(FileSessionStorage storage,
                                                 SignalProtocolAddress address) {
        byte[] bytes = storage == null ? null : storage.getBytes(address);
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("PQ session not found for " + address);
        }
        return parseRecord(bytes);
    }

    private static Wa.RecordStructure parseRecord(byte[] bytes) {
        try {
            Wa.RecordStructure record = Wa.RecordStructure.parseFrom(bytes);
            if (!record.hasCurrentSession()) {
                throw new IllegalArgumentException("PQ session record has no current session");
            }
            return record;
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalArgumentException("corrupt PQ session record", e);
        }
    }
}
