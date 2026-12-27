package id.jawa.feature.appstate;

import com.google.protobuf.ByteString;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AppStateWriteTest {

    private static final SecureRandom RANDOM = new SecureRandom();

    private static AppStateKey randomKey() {
        byte[] id = new byte[16];
        byte[] data = new byte[32];
        RANDOM.nextBytes(id);
        RANDOM.nextBytes(data);
        return new AppStateKey(id, data);
    }

    private record Fixture(FileAppStateKeyStorage keys, AppStateProcessor processor,
                           AppStateStateStore states, AppStateKey key) {}

    private Fixture fixture(Path dir) {
        FileAppStateKeyStorage keys = new FileAppStateKeyStorage(dir.resolve("keys"));
        AppStateKey key = randomKey();
        keys.put(key, 1_700_000_000_000L);
        return new Fixture(keys, new AppStateProcessor(keys),
            new AppStateStateStore(dir.resolve("state")), key);
    }

    @Test
    void encodeDecodeRoundTripWithMacValidation(@TempDir Path dir) {
        Fixture f = fixture(dir);
        var pending = AppStateActions.pin("62812@s.whatsapp.net", true);
        var encoded = f.processor().encode(f.key(), pending.operation(),
            pending.indexBytes(), pending.value());

        AppStateProcessor.Mutation decoded = f.processor().decode(encoded.mutation(), true);
        assertThat(decoded.action().getIndex().toStringUtf8())
            .isEqualTo("[\"pin_v1\",\"62812@s.whatsapp.net\"]");
        assertThat(decoded.action().getValue().getPinAction().getPinned()).isTrue();
    }

    @Test
    void tamperedMutationFailsMacValidation(@TempDir Path dir) {
        Fixture f = fixture(dir);
        var pending = AppStateActions.mute("62812@s.whatsapp.net",
            System.currentTimeMillis() + 3_600_000);
        var encoded = f.processor().encode(f.key(), pending.operation(),
            pending.indexBytes(), pending.value());

        byte[] blob = encoded.mutation().getRecord().getValue().getBlob().toByteArray();
        blob[20] ^= 1;
        Wa.SyncdMutation tampered = encoded.mutation().toBuilder()
            .setRecord(encoded.mutation().getRecord().toBuilder()
                .setValue(Wa.SyncdValue.newBuilder().setBlob(ByteString.copyFrom(blob))))
            .build();
        assertThatThrownBy(() -> f.processor().decode(tampered, true))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("MAC mismatch");
    }

    @Test
    void actionCollectionsAndIndexes() {
        assertThat(AppStateActions.pin("a@s.whatsapp.net", true).collection())
            .isEqualTo(PatchName.REGULAR_LOW);
        assertThat(AppStateActions.archive("a@s.whatsapp.net", true, 0).index())
            .containsExactly("archive", "a@s.whatsapp.net");
        assertThat(AppStateActions.mute("a@s.whatsapp.net", 0).collection())
            .isEqualTo(PatchName.REGULAR_HIGH);
        assertThat(AppStateActions.markChatAsRead("a@s.whatsapp.net", true, 0).index().get(0))
            .isEqualTo("markChatAsRead");
        assertThat(AppStateActions.saveContact("a@s.whatsapp.net", "Full", "First").collection())
            .isEqualTo(PatchName.CRITICAL_UNBLOCK_LOW);
        assertThat(AppStateActions.removeContact("a@s.whatsapp.net").operation())
            .isEqualTo(Wa.SyncdMutation.SyncdOperation.REMOVE);
        assertThat(AppStateActions.editLabel("7", "VIP", 3, false).index())
            .containsExactly("label_edit", "7");
        assertThat(AppStateActions.labelChat("7", "a@s.whatsapp.net", true).index())
            .containsExactly("label_jid", "7", "a@s.whatsapp.net");
    }

    /** Minimal in-memory syncd server: validates client patches with the same MAC rules. */
    private static final class FakeServer implements AppStateManager.IqSender {
        private final Fixture f;
        private AppStateCollectionState serverState = AppStateCollectionState.empty();
        private final List<Wa.SyncdRecord> snapshotRecords = new ArrayList<>();
        boolean conflictOnce;
        int uploads;
        private final List<Wa.SyncdPatch> serverPatches = new ArrayList<>();

        FakeServer(Fixture f) { this.f = f; }

        void seedSnapshot(List<AppStateActions.Pending> seed) {
            List<byte[]> add = new ArrayList<>();
            Map<String, String> mutations = new java.util.LinkedHashMap<>();
            for (var p : seed) {
                var e = f.processor().encode(f.key(), p.operation(), p.indexBytes(), p.value());
                snapshotRecords.add(e.mutation().getRecord());
                add.add(e.valueMac());
                mutations.put(AppStateCollectionState.b64(e.indexMac()),
                    AppStateCollectionState.b64(e.valueMac()));
            }
            byte[] hash = LtHash.WA_PATCH_INTEGRITY.subtractThenAdd(
                new byte[128], new byte[0][], add.toArray(new byte[0][]));
            serverState = new AppStateCollectionState(3, hash, mutations);
        }

        @Override
        public CompletableFuture<BinaryNode> send(BinaryNode iq) {
            BinaryNode collection = iq.child("sync").child("collection");
            PatchName name = PatchName.fromWire(collection.attr("name"));
            BinaryNode patchNode = collection.child("patch");
            if (patchNode != null) {
                uploads++;
                long fromVersion = Long.parseLong(collection.attr("version"));
                if (conflictOnce) {
                    conflictOnce = false;
                    // Another device wrote first: advance server state by one patch.
                    var other = AppStateActions.archive("999@s.whatsapp.net", true, 0);
                    var e = f.processor().encode(f.key(), other.operation(),
                        other.indexBytes(), other.value());
                    var built = f.processor().buildPatch(f.key(), name, serverState, List.of(e));
                    serverPatches.add(built.patch());
                    serverState = built.newState();
                    return CompletableFuture.completedFuture(new BinaryNode("iq",
                        Map.of("id", iq.attr("id"), "type", "error"),
                        List.of(new BinaryNode("error", Map.of("code", "409"), null))));
                }
                if (fromVersion != serverState.version()) {
                    return CompletableFuture.completedFuture(new BinaryNode("iq",
                        Map.of("id", iq.attr("id"), "type", "error"),
                        List.of(new BinaryNode("error", Map.of("code", "409"), null))));
                }
                try {
                    Wa.SyncdPatch patch = Wa.SyncdPatch.parseFrom(patchNode.bytesContent());
                    serverPatches.add(patch);
                    serverState = f.processor().applyPatch(name, serverState, patch).state();
                } catch (Exception e) {
                    return CompletableFuture.failedFuture(e);
                }
                return CompletableFuture.completedFuture(resultIq(iq, name, null));
            }
            if ("true".equals(collection.attr("return_snapshot"))) {
                byte[] mac = f.processor().generateSnapshotMac(f.key(), serverState.hash(),
                    serverState.version(), name);
                Wa.SyncdSnapshot snapshot = Wa.SyncdSnapshot.newBuilder()
                    .setVersion(Wa.SyncdVersion.newBuilder().setVersion(serverState.version()))
                    .addAllRecords(snapshotRecords)
                    .setMac(ByteString.copyFrom(mac))
                    .setKeyId(Wa.KeyId.newBuilder().setId(ByteString.copyFrom(f.key().keyId())))
                    .build();
                BinaryNode snapshotNode = new BinaryNode("snapshot", Map.of(), snapshot.toByteArray());
                return CompletableFuture.completedFuture(resultIq(iq, name, snapshotNode));
            }
            long fromVersion = Long.parseLong(collection.attr("version"));
            List<BinaryNode> patchNodes = new ArrayList<>();
            for (Wa.SyncdPatch patch : serverPatches) {
                if (patch.getVersion().getVersion() > fromVersion) {
                    patchNodes.add(new BinaryNode("patch", Map.of(), patch.toByteArray()));
                }
            }
            BinaryNode patchesNode = new BinaryNode("patches", Map.of(), patchNodes);
            return CompletableFuture.completedFuture(resultIq(iq, name, patchesNode));
        }

        private BinaryNode resultIq(BinaryNode iq, PatchName name, BinaryNode child) {
            BinaryNode collection = new BinaryNode("collection",
                Map.of("name", name.wire, "version", Long.toString(serverState.version()),
                    "has_more_patches", "false"),
                child == null ? null : List.of(child));
            return new BinaryNode("iq", Map.of("id", iq.attr("id"), "type", "result"),
                List.of(new BinaryNode("sync", Map.of(), List.of(collection))));
        }
    }

    @Test
    void syncSnapshotThenWritePin(@TempDir Path dir) throws Exception {
        Fixture f = fixture(dir);
        FakeServer server = new FakeServer(f);
        server.seedSnapshot(List.of(AppStateActions.pin("111@s.whatsapp.net", true)));
        AtomicInteger ids = new AtomicInteger();
        AppStateManager manager = new AppStateManager(f.keys(), f.processor(), f.states(),
            server, () -> "iq-" + ids.incrementAndGet());

        List<AppStateProcessor.Mutation> seen = manager.sync(PatchName.REGULAR_LOW).get();
        assertThat(seen).hasSize(1);
        assertThat(manager.state(PatchName.REGULAR_LOW).version()).isEqualTo(3);

        manager.write(List.of(AppStateActions.pin("62812@s.whatsapp.net", true))).get();
        assertThat(server.uploads).isEqualTo(1);
        assertThat(server.serverState.version()).isEqualTo(4);
        assertThat(manager.state(PatchName.REGULAR_LOW).version()).isEqualTo(4);
        assertThat(manager.state(PatchName.REGULAR_LOW).hash())
            .isEqualTo(server.serverState.hash());
        assertThat(manager.state(PatchName.REGULAR_LOW).mutations()).hasSize(2);

        // State survives a fresh store over the same directory.
        AppStateStateStore reopened = new AppStateStateStore(dir.resolve("state"));
        assertThat(reopened.load(PatchName.REGULAR_LOW).version()).isEqualTo(4);
    }

    @Test
    void writeRetriesOnceOnVersionConflict(@TempDir Path dir) throws Exception {
        Fixture f = fixture(dir);
        FakeServer server = new FakeServer(f);
        server.seedSnapshot(List.of());
        server.conflictOnce = true;
        AtomicInteger ids = new AtomicInteger();
        AppStateManager manager = new AppStateManager(f.keys(), f.processor(), f.states(),
            server, () -> "iq-" + ids.incrementAndGet());

        manager.write(List.of(AppStateActions.archive("62812@s.whatsapp.net", true, 0))).get();
        assertThat(server.uploads).isEqualTo(2);
        assertThat(manager.state(PatchName.REGULAR_LOW).version())
            .isEqualTo(server.serverState.version());
        assertThat(manager.state(PatchName.REGULAR_LOW).hash())
            .isEqualTo(server.serverState.hash());
    }

    @Test
    void tamperedSnapshotMacRejected(@TempDir Path dir) {
        Fixture f = fixture(dir);
        var pending = AppStateActions.pin("111@s.whatsapp.net", true);
        var e = f.processor().encode(f.key(), pending.operation(),
            pending.indexBytes(), pending.value());
        Wa.SyncdSnapshot snapshot = Wa.SyncdSnapshot.newBuilder()
            .setVersion(Wa.SyncdVersion.newBuilder().setVersion(1))
            .addRecords(e.mutation().getRecord())
            .setMac(ByteString.copyFrom(new byte[32]))
            .setKeyId(Wa.KeyId.newBuilder().setId(ByteString.copyFrom(f.key().keyId())))
            .build();
        assertThatThrownBy(() -> f.processor().applySnapshot(PatchName.REGULAR_LOW, snapshot))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("snapshot MAC mismatch");
    }

    @Test
    void latestKeyTracksNewestShare(@TempDir Path dir) {
        FileAppStateKeyStorage keys = new FileAppStateKeyStorage(dir.resolve("keys"));
        AppStateKey older = randomKey();
        AppStateKey newer = randomKey();
        keys.put(older, 1000);
        keys.put(newer, 2000);
        keys.put(older, 500);
        assertThat(keys.latest().keyId()).isEqualTo(newer.keyId());

        FileAppStateKeyStorage reopened = new FileAppStateKeyStorage(dir.resolve("keys"));
        assertThat(reopened.latest().keyId()).isEqualTo(newer.keyId());
    }

    @Test
    void syncDownloadsExternalSnapshotAndMutations(@TempDir Path dir) throws Exception {
        Fixture f = fixture(dir);
        var pin = AppStateActions.pin("111@s.whatsapp.net", true);
        var pinEncoded = f.processor().encode(f.key(), pin.operation(),
            pin.indexBytes(), pin.value());
        byte[] snapshotHash = LtHash.WA_PATCH_INTEGRITY.subtractThenAdd(
            new byte[128], new byte[0][], new byte[][]{pinEncoded.valueMac()});
        Wa.SyncdSnapshot snapshot = Wa.SyncdSnapshot.newBuilder()
            .setVersion(Wa.SyncdVersion.newBuilder().setVersion(3))
            .addRecords(pinEncoded.mutation().getRecord())
            .setMac(ByteString.copyFrom(f.processor().generateSnapshotMac(
                f.key(), snapshotHash, 3, PatchName.REGULAR_LOW)))
            .setKeyId(Wa.KeyId.newBuilder().setId(ByteString.copyFrom(f.key().keyId())))
            .build();
        byte[] snapshotBytes = snapshot.toByteArray();

        AppStateCollectionState state3 = new AppStateCollectionState(3, snapshotHash,
            Map.of(AppStateCollectionState.b64(pinEncoded.indexMac()),
                AppStateCollectionState.b64(pinEncoded.valueMac())));
        var archive = AppStateActions.archive("222@s.whatsapp.net", true, 0);
        var archiveEncoded = f.processor().encode(f.key(), archive.operation(),
            archive.indexBytes(), archive.value());
        var built = f.processor().buildPatch(f.key(), PatchName.REGULAR_LOW,
            state3, List.of(archiveEncoded));
        Wa.SyncdPatch externalPatch = built.patch().toBuilder()
            .clearMutations()
            .setExternalMutations(Wa.ExternalBlobReference.newBuilder()
                .setDirectPath("/external-mutations")
                .setFileSizeBytes(Wa.SyncdMutations.newBuilder()
                    .addMutations(archiveEncoded.mutation()).build().toByteArray().length))
            .build();
        byte[] snapshotSha = MessageDigest.getInstance("SHA-256").digest(snapshotBytes);
        byte[] mutationBytes = Wa.SyncdMutations.newBuilder()
            .addMutations(archiveEncoded.mutation()).build().toByteArray();

        AppStateManager.IqSender sender = iq -> {
            BinaryNode collection = new BinaryNode("collection",
                Map.of("name", PatchName.REGULAR_LOW.wire, "has_more_patches", "false"),
                List.of(
                    new BinaryNode("snapshot", Map.of(),
                        Wa.ExternalBlobReference.newBuilder()
                            .setDirectPath("/external-snapshot")
                            .setFileSizeBytes(snapshotBytes.length)
                            .setFileSha256(ByteString.copyFrom(snapshotSha))
                            .build().toByteArray()),
                    new BinaryNode("patches", Map.of(),
                        List.of(new BinaryNode("patch", Map.of(),
                            externalPatch.toByteArray())))));
            return CompletableFuture.completedFuture(new BinaryNode("iq",
                Map.of("id", iq.attr("id"), "type", "result"),
                List.of(new BinaryNode("sync", Map.of(), List.of(collection)))));
        };
        AppStateManager manager = new AppStateManager(f.keys(), f.processor(), f.states(),
            sender, () -> "iq-1", ref -> CompletableFuture.completedFuture(
                "/external-snapshot".equals(ref.getDirectPath())
                    ? snapshotBytes : mutationBytes));

        List<AppStateProcessor.Mutation> seen = manager.sync(PatchName.REGULAR_LOW).get();
        assertThat(seen).hasSize(2);
        assertThat(manager.state(PatchName.REGULAR_LOW).version()).isEqualTo(4);
        assertThat(manager.state(PatchName.REGULAR_LOW).hash())
            .isEqualTo(built.newState().hash());
    }
}
