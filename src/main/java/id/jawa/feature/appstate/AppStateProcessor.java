package id.jawa.feature.appstate;


import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import id.jawa.proto.Wa;
import id.jawa.protocol.crypto.AesCbc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class AppStateProcessor {

    private static final Logger LOG = LoggerFactory.getLogger(AppStateProcessor.class);

    private final FileAppStateKeyStorage keyStorage;

    public AppStateProcessor(FileAppStateKeyStorage keyStorage) {
        this.keyStorage = keyStorage;
    }

    public record Mutation(
        Wa.SyncdMutation.SyncdOperation operation,
        Wa.SyncActionData action,
        byte[] indexMac,
        byte[] valueMac
    ) {}

    public Mutation decode(Wa.SyncdMutation mutation) {
        return decode(mutation, false);
    }

    public Mutation decode(Wa.SyncdMutation mutation, boolean validateMacs) {
        byte[] keyId = mutation.getRecord().getKeyId().getId().toByteArray();
        AppStateKey key = keyStorage.get(keyId);
        if (key == null) {
            throw new IllegalStateException("missing app-state key id=" + hex(keyId));
        }
        AppStateKey.Expanded ek = key.expand();

        byte[] blob = mutation.getRecord().getValue().getBlob().toByteArray();
        if (blob.length < 32 + 16) {
            throw new IllegalStateException("blob too short for IV + MAC: len=" + blob.length);
        }

        byte[] valueMac = Arrays.copyOfRange(blob, blob.length - 32, blob.length);
        byte[] content  = Arrays.copyOfRange(blob, 0, blob.length - 32);

        if (validateMacs) {
            byte[] expected = generateContentMac(mutation.getOperation(), content, keyId, ek.valueMac());
            if (!constantTimeEquals(expected, valueMac)) {
                throw new IllegalStateException("value MAC mismatch");
            }
        }

        byte[] iv         = Arrays.copyOfRange(content, 0, 16);
        byte[] ciphertext = Arrays.copyOfRange(content, 16, content.length);

        byte[] plaintext = AesCbc.decrypt(ek.valueEnc(), iv, ciphertext);

        Wa.SyncActionData action;
        try {
            action = Wa.SyncActionData.parseFrom(plaintext);
        } catch (InvalidProtocolBufferException e) {
            throw new IllegalStateException("malformed SyncActionData", e);
        }

        byte[] indexMac = mutation.getRecord().getIndex().getBlob().toByteArray();
        if (validateMacs) {
            byte[] expected = hmacSha256(ek.index(), action.getIndex().toByteArray());
            if (!constantTimeEquals(expected, indexMac)) {
                throw new IllegalStateException("index MAC mismatch");
            }
        }

        return new Mutation(mutation.getOperation(), action, indexMac, valueMac);
    }

    public List<Mutation> decodePatch(Wa.SyncdPatch patch, boolean validateMacs) {
        List<Mutation> out = new ArrayList<>();
        for (Wa.SyncdMutation m : patch.getMutationsList()) {
            try {
                out.add(decode(m, validateMacs));
            } catch (RuntimeException e) {
                LOG.warn("Skip un-decodable patch mutation: {}", e.toString());
            }
        }
        return out;
    }

    public List<Mutation> decodeSnapshot(Wa.SyncdSnapshot snapshot, boolean validateMacs) {
        List<Mutation> out = new ArrayList<>();
        for (Wa.SyncdRecord rec : snapshot.getRecordsList()) {
            Wa.SyncdMutation wrap = Wa.SyncdMutation.newBuilder()
                .setOperation(Wa.SyncdMutation.SyncdOperation.SET)
                .setRecord(rec)
                .build();
            try {
                out.add(decode(wrap, validateMacs));
            } catch (RuntimeException e) {
                LOG.warn("Skip un-decodable snapshot record: {}", e.toString());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Write path + MAC validation (syncd anti-tampering)
    // ------------------------------------------------------------------

    private static final SecureRandom RANDOM = new SecureRandom();

    /** One mutation ready to upload: proto plus the MACs the hash update needs. */
    public record EncodedMutation(Wa.SyncdMutation mutation, byte[] indexMac, byte[] valueMac) {}

    /**
     * Encrypts and MACs one outgoing mutation with the given (latest) key.
     * {@code index} is the JSON index bytes, e.g. {@code ["pin_v1","62812@s.whatsapp.net"]}.
     */
    public EncodedMutation encode(AppStateKey key, Wa.SyncdMutation.SyncdOperation operation,
                                  byte[] index, Wa.SyncActionValue value) {
        AppStateKey.Expanded ek = key.expand();
        byte[] indexMac = hmacSha256(ek.index(), index);

        Wa.SyncActionData action = Wa.SyncActionData.newBuilder()
            .setIndex(ByteString.copyFrom(index))
            .setValue(value)
            .setVersion(2)
            .build();
        byte[] iv = new byte[16];
        RANDOM.nextBytes(iv);
        byte[] ciphertext = AesCbc.encrypt(ek.valueEnc(), iv, action.toByteArray());
        byte[] content = concat(iv, ciphertext);
        byte[] valueMac = generateContentMac(operation, content, key.keyId(), ek.valueMac());
        byte[] blob = concat(content, valueMac);

        Wa.SyncdMutation mutation = Wa.SyncdMutation.newBuilder()
            .setOperation(operation)
            .setRecord(Wa.SyncdRecord.newBuilder()
                .setIndex(Wa.SyncdIndex.newBuilder().setBlob(ByteString.copyFrom(indexMac)))
                .setValue(Wa.SyncdValue.newBuilder().setBlob(ByteString.copyFrom(blob)))
                .setKeyId(Wa.KeyId.newBuilder().setId(ByteString.copyFrom(key.keyId()))))
            .build();
        return new EncodedMutation(mutation, indexMac, valueMac);
    }

    /** snapshotMac = HMAC-SHA256(snapshotMacKey, hash || versionBE64 || collectionName). */
    public byte[] generateSnapshotMac(AppStateKey key, byte[] hash, long version, PatchName name) {
        return hmacSha256(key.expand().snapshotMac(),
            concat(hash, uint64Be(version), name.wire.getBytes(StandardCharsets.UTF_8)));
    }

    /** patchMac = HMAC-SHA256(patchMacKey, snapshotMac || valueMacs... || versionBE64 || name). */
    public byte[] generatePatchMac(AppStateKey key, byte[] snapshotMac, List<byte[]> valueMacs,
                                   long version, PatchName name) {
        byte[][] parts = new byte[valueMacs.size() + 3][];
        parts[0] = snapshotMac;
        for (int i = 0; i < valueMacs.size(); i++) parts[i + 1] = valueMacs.get(i);
        parts[parts.length - 2] = uint64Be(version);
        parts[parts.length - 1] = name.wire.getBytes(StandardCharsets.UTF_8);
        return hmacSha256(key.expand().patchMac(), concat(parts));
    }

    /**
     * Builds an outgoing patch for {@code state} (version+1) and returns it
     * together with the state as it will look once the server accepts it.
     */
    public record BuiltPatch(Wa.SyncdPatch patch, AppStateCollectionState newState) {}

    public BuiltPatch buildPatch(AppStateKey key, PatchName name, AppStateCollectionState state,
                                 List<EncodedMutation> encoded) {
        long newVersion = state.version() + 1;
        Map<String, String> mutations = new LinkedHashMap<>(state.mutations());
        List<byte[]> subtract = new ArrayList<>();
        List<byte[]> add = new ArrayList<>();
        List<byte[]> valueMacs = new ArrayList<>();
        for (EncodedMutation e : encoded) {
            String indexB64 = AppStateCollectionState.b64(e.indexMac());
            String previous = mutations.remove(indexB64);
            if (previous != null) subtract.add(AppStateCollectionState.unb64(previous));
            if (e.mutation().getOperation() == Wa.SyncdMutation.SyncdOperation.SET) {
                mutations.put(indexB64, AppStateCollectionState.b64(e.valueMac()));
                add.add(e.valueMac());
            }
            valueMacs.add(e.valueMac());
        }
        byte[] newHash = LtHash.WA_PATCH_INTEGRITY.subtractThenAdd(state.hash(),
            subtract.toArray(new byte[0][]), add.toArray(new byte[0][]));
        byte[] snapshotMac = generateSnapshotMac(key, newHash, newVersion, name);
        byte[] patchMac = generatePatchMac(key, snapshotMac, valueMacs, newVersion, name);

        Wa.SyncdPatch.Builder patch = Wa.SyncdPatch.newBuilder()
            .setVersion(Wa.SyncdVersion.newBuilder().setVersion(newVersion))
            .setSnapshotMac(ByteString.copyFrom(snapshotMac))
            .setPatchMac(ByteString.copyFrom(patchMac))
            .setKeyId(Wa.KeyId.newBuilder().setId(ByteString.copyFrom(key.keyId())));
        for (EncodedMutation e : encoded) patch.addMutations(e.mutation());
        return new BuiltPatch(patch.build(),
            new AppStateCollectionState(newVersion, newHash, mutations));
    }

    /**
     * Validates a snapshot (per-record MACs, LtHash, snapshot MAC) and returns
     * the resulting state plus decoded mutations. Throws on any MAC mismatch.
     */
    public record Applied(AppStateCollectionState state, List<Mutation> mutations) {}

    public Applied applySnapshot(PatchName name, Wa.SyncdSnapshot snapshot) {
        AppStateKey key = requireKey(snapshot.getKeyId().getId().toByteArray());
        Map<String, String> mutations = new LinkedHashMap<>();
        List<byte[]> add = new ArrayList<>();
        List<Mutation> decoded = new ArrayList<>();
        for (Wa.SyncdRecord rec : snapshot.getRecordsList()) {
            Wa.SyncdMutation wrap = Wa.SyncdMutation.newBuilder()
                .setOperation(Wa.SyncdMutation.SyncdOperation.SET)
                .setRecord(rec)
                .build();
            Mutation m = decode(wrap, true);
            decoded.add(m);
            mutations.put(AppStateCollectionState.b64(m.indexMac()),
                AppStateCollectionState.b64(m.valueMac()));
            add.add(m.valueMac());
        }
        byte[] hash = LtHash.WA_PATCH_INTEGRITY.subtractThenAdd(
            new byte[AppStateCollectionState.HASH_LENGTH], new byte[0][], add.toArray(new byte[0][]));
        long version = snapshot.getVersion().getVersion();
        byte[] expectedMac = generateSnapshotMac(key, hash, version, name);
        if (!constantTimeEquals(expectedMac, snapshot.getMac().toByteArray())) {
            throw new IllegalStateException("snapshot MAC mismatch for " + name.wire);
        }
        return new Applied(new AppStateCollectionState(version, hash, mutations), decoded);
    }

    /**
     * Validates a patch against {@code state} (per-mutation MACs, patch MAC,
     * resulting snapshot MAC) and returns the advanced state plus decoded
     * mutations. Throws on any MAC mismatch or version gap.
     */
    public Applied applyPatch(PatchName name, AppStateCollectionState state, Wa.SyncdPatch patch) {
        return applyPatch(name, state, patch, List.of());
    }

    public Applied applyPatch(PatchName name, AppStateCollectionState state, Wa.SyncdPatch patch,
                              List<Wa.SyncdMutation> externalMutations) {
        long version = patch.getVersion().getVersion();
        if (version != state.version() + 1) {
            throw new IllegalStateException("patch version gap for " + name.wire
                + ": state=" + state.version() + " patch=" + version);
        }
        AppStateKey key = requireKey(patch.getKeyId().getId().toByteArray());

        List<Mutation> decoded = new ArrayList<>();
        List<byte[]> valueMacs = new ArrayList<>();
        for (Wa.SyncdMutation m : patch.getMutationsList()) {
            Mutation d = decode(m, true);
            decoded.add(d);
            valueMacs.add(d.valueMac());
        }
        for (Wa.SyncdMutation m : externalMutations) {
            Mutation d = decode(m, true);
            decoded.add(d);
            valueMacs.add(d.valueMac());
        }
        byte[] expectedPatchMac = generatePatchMac(key, patch.getSnapshotMac().toByteArray(),
            valueMacs, version, name);
        if (!constantTimeEquals(expectedPatchMac, patch.getPatchMac().toByteArray())) {
            throw new IllegalStateException("patch MAC mismatch for " + name.wire);
        }

        Map<String, String> mutations = new LinkedHashMap<>(state.mutations());
        List<byte[]> subtract = new ArrayList<>();
        List<byte[]> add = new ArrayList<>();
        for (Mutation d : decoded) {
            String indexB64 = AppStateCollectionState.b64(d.indexMac());
            String previous = mutations.remove(indexB64);
            if (previous != null) subtract.add(AppStateCollectionState.unb64(previous));
            if (d.operation() == Wa.SyncdMutation.SyncdOperation.SET) {
                mutations.put(indexB64, AppStateCollectionState.b64(d.valueMac()));
                add.add(d.valueMac());
            }
        }
        byte[] newHash = LtHash.WA_PATCH_INTEGRITY.subtractThenAdd(state.hash(),
            subtract.toArray(new byte[0][]), add.toArray(new byte[0][]));
        byte[] expectedSnapshotMac = generateSnapshotMac(key, newHash, version, name);
        if (!constantTimeEquals(expectedSnapshotMac, patch.getSnapshotMac().toByteArray())) {
            throw new IllegalStateException("patch snapshot MAC mismatch for " + name.wire);
        }
        return new Applied(new AppStateCollectionState(version, newHash, mutations), decoded);
    }

    private AppStateKey requireKey(byte[] keyId) {
        AppStateKey key = keyStorage.get(keyId);
        if (key == null) {
            throw new IllegalStateException("missing app-state key id=" + hex(keyId));
        }
        return key;
    }

    private static byte[] concat(byte[]... parts) {
        int len = 0;
        for (byte[] p : parts) len += p.length;
        byte[] out = new byte[len];
        int pos = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, pos, p.length);
            pos += p.length;
        }
        return out;
    }

    private static byte[] generateContentMac(Wa.SyncdMutation.SyncdOperation op,
                                             byte[] content, byte[] keyId, byte[] macKey) {
        byte[] operationBytes = new byte[] { (byte) (op.getNumber() + 1) };
        byte[] keyDataLen = uint64Be(keyId.length + 1);
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(macKey, "HmacSHA512"));
            mac.update(operationBytes);
            mac.update(keyId);
            mac.update(content);
            mac.update(keyDataLen);
            byte[] full = mac.doFinal();
            return Arrays.copyOfRange(full, 0, 32);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA512 init failed", e);
        }
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 init failed", e);
        }
    }

    private static byte[] uint64Be(long value) {
        byte[] out = new byte[8];
        for (int i = 7; i >= 0; i--) {
            out[i] = (byte) (value & 0xFF);
            value >>>= 8;
        }
        return out;
    }

    private static boolean constantTimeEquals(byte[] a, byte[] b) {
        if (a.length != b.length) return false;
        int diff = 0;
        for (int i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
        return diff == 0;
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
