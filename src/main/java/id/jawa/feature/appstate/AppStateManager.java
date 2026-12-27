package id.jawa.feature.appstate;

import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.protobuf.InvalidProtocolBufferException;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Orchestrates app-state sync and writes: fetches snapshot/patches with full
 * MAC validation into the persisted collection state, and uploads outgoing
 * mutation patches (resyncing and retrying once on a version conflict).
 */
public final class AppStateManager {

    private static final Logger LOG = LoggerFactory.getLogger(AppStateManager.class);
    private static final int MAX_SYNC_ROUNDS = 10;

    /** Sends one IQ stanza and completes with the result stanza. */
    public interface IqSender {
        CompletableFuture<BinaryNode> send(BinaryNode iq);
    }

    public interface BlobDownloader {
        CompletableFuture<byte[]> download(Wa.ExternalBlobReference ref);
    }

    private final FileAppStateKeyStorage keyStorage;
    private final AppStateProcessor processor;
    private final AppStateStateStore stateStore;
    private final IqSender iqSender;
    private final Supplier<String> iqIdSupplier;
    private final BlobDownloader blobDownloader;

    public AppStateManager(FileAppStateKeyStorage keyStorage, AppStateProcessor processor,
                           AppStateStateStore stateStore, IqSender iqSender,
                           Supplier<String> iqIdSupplier) {
        this(keyStorage, processor, stateStore, iqSender, iqIdSupplier, null);
    }

    public AppStateManager(FileAppStateKeyStorage keyStorage, AppStateProcessor processor,
                           AppStateStateStore stateStore, IqSender iqSender,
                           Supplier<String> iqIdSupplier, BlobDownloader blobDownloader) {
        this.keyStorage = keyStorage;
        this.processor = processor;
        this.stateStore = stateStore;
        this.iqSender = iqSender;
        this.iqIdSupplier = iqIdSupplier;
        this.blobDownloader = blobDownloader;
    }

    public AppStateCollectionState state(PatchName name) {
        return stateStore.load(name);
    }

    /**
     * Syncs one collection to the server's current version, validating every
     * mutation, patch, and snapshot MAC. Returns the decoded mutations seen.
     */
    public CompletableFuture<List<AppStateProcessor.Mutation>> sync(PatchName name) {
        return syncRound(name, new ArrayList<>(), 0);
    }

    private CompletableFuture<List<AppStateProcessor.Mutation>> syncRound(
            PatchName name, List<AppStateProcessor.Mutation> seen, int round) {
        AppStateCollectionState state = stateStore.load(name);
        BinaryNode iq = state == null
            ? AppStateSyncQuery.buildSnapshotRequest(iqIdSupplier.get(), name)
            : AppStateSyncQuery.buildPatchRequest(iqIdSupplier.get(), name, state.version());
        return iqSender.send(iq).thenCompose(resp -> {
            if ("error".equals(resp.attr("type"))) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                    "app-state sync rejected for " + name.wire + ": " + resp));
            }
            AppStateSyncQuery.PatchList list = AppStateSyncQuery.parseResponse(resp);
            if (list == null) return CompletableFuture.completedFuture(seen);
            return resolveSnapshot(name, state, list, seen)
                .thenCompose(current -> applyPatches(name, current, list.patches(), 0, seen))
                .thenCompose(current -> {
                    stateStore.save(name, current);
                    LOG.debug("App-state sync {} -> version {} ({} mutation(s) this round)",
                        name.wire, current.version(), seen.size());
                    if (list.hasMorePatches() && round + 1 < MAX_SYNC_ROUNDS) {
                        return syncRound(name, seen, round + 1);
                    }
                    return CompletableFuture.completedFuture(seen);
                });
        });
    }

    private CompletableFuture<AppStateCollectionState> resolveSnapshot(
            PatchName name, AppStateCollectionState state,
            AppStateSyncQuery.PatchList list,
            List<AppStateProcessor.Mutation> seen) {
        if (list.snapshot() != null) {
            try {
                AppStateProcessor.Applied applied =
                    processor.applySnapshot(name, list.snapshot());
                seen.addAll(applied.mutations());
                return CompletableFuture.completedFuture(applied.state());
            } catch (RuntimeException e) {
                return CompletableFuture.failedFuture(e);
            }
        }
        if (list.externalSnapshot() != null && state == null) {
            return downloadBlob(list.externalSnapshot()).thenApply(bytes -> {
                try {
                    Wa.SyncdSnapshot snapshot = Wa.SyncdSnapshot.parseFrom(bytes);
                    AppStateProcessor.Applied applied =
                        processor.applySnapshot(name, snapshot);
                    seen.addAll(applied.mutations());
                    return applied.state();
                } catch (InvalidProtocolBufferException e) {
                    throw new IllegalStateException(
                        "external app-state snapshot is not a SyncdSnapshot", e);
                }
            });
        }
        return CompletableFuture.completedFuture(
            state == null ? AppStateCollectionState.empty() : state);
    }

    private CompletableFuture<AppStateCollectionState> applyPatches(
            PatchName name, AppStateCollectionState current,
            List<Wa.SyncdPatch> patches, int index,
            List<AppStateProcessor.Mutation> seen) {
        if (index >= patches.size()) {
            return CompletableFuture.completedFuture(current);
        }
        Wa.SyncdPatch patch = patches.get(index);
        if (patch.getVersion().getVersion() <= current.version()) {
            return applyPatches(name, current, patches, index + 1, seen);
        }
        CompletableFuture<List<Wa.SyncdMutation>> external = patch.hasExternalMutations()
            ? downloadBlob(patch.getExternalMutations()).thenApply(bytes -> {
                try {
                    return Wa.SyncdMutations.parseFrom(bytes).getMutationsList();
                } catch (InvalidProtocolBufferException e) {
                    throw new IllegalStateException(
                        "external app-state mutations are not SyncdMutations", e);
                }
            })
            : CompletableFuture.completedFuture(List.of());
        return external.thenCompose(mutations -> {
            AppStateProcessor.Applied applied =
                processor.applyPatch(name, current, patch, mutations);
            seen.addAll(applied.mutations());
            return applyPatches(name, applied.state(), patches, index + 1, seen);
        });
    }

    private CompletableFuture<byte[]> downloadBlob(Wa.ExternalBlobReference ref) {
        if (blobDownloader == null) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                "external app-state blob download not configured"));
        }
        return blobDownloader.download(ref).thenApply(bytes -> {
            if (bytes == null) {
                throw new IllegalStateException("external app-state blob download returned null");
            }
            if (ref.hasFileSizeBytes() && ref.getFileSizeBytes() > 0
                    && bytes.length != ref.getFileSizeBytes()) {
                throw new IllegalStateException("external app-state blob size mismatch: "
                    + bytes.length + " != " + ref.getFileSizeBytes());
            }
            if (ref.getFileSha256().size() > 0) {
                byte[] actual;
                try {
                    actual = MessageDigest.getInstance("SHA-256").digest(bytes);
                } catch (Exception e) {
                    throw new IllegalStateException("SHA-256 unavailable", e);
                }
                if (!Arrays.equals(actual, ref.getFileSha256().toByteArray())) {
                    throw new IllegalStateException("external app-state blob SHA-256 mismatch");
                }
            }
            return bytes;
        });
    }

    /**
     * Writes mutations that all belong to one collection: syncs first, then
     * uploads one patch. On a server version conflict it resyncs and retries
     * once. Completes with the server response stanza.
     */
    public CompletableFuture<BinaryNode> write(List<AppStateActions.Pending> pending) {
        if (pending.isEmpty()) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("no app-state mutations to write"));
        }
        PatchName name = pending.get(0).collection();
        for (AppStateActions.Pending p : pending) {
            if (p.collection() != name) {
                return CompletableFuture.failedFuture(new IllegalArgumentException(
                    "all mutations in one patch must share a collection"));
            }
        }
        return sync(name).thenCompose(ignored -> upload(name, pending, false));
    }

    private CompletableFuture<BinaryNode> upload(PatchName name,
                                                 List<AppStateActions.Pending> pending,
                                                 boolean retried) {
        AppStateKey key = keyStorage.latest();
        if (key == null) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                "no app-state key known yet: wait for the primary device to share one"));
        }
        AppStateCollectionState state = stateStore.load(name);
        if (state == null) state = AppStateCollectionState.empty();

        List<AppStateProcessor.EncodedMutation> encoded = new ArrayList<>();
        for (AppStateActions.Pending p : pending) {
            encoded.add(processor.encode(key, p.operation(), p.indexBytes(), p.value()));
        }
        AppStateProcessor.BuiltPatch built = processor.buildPatch(key, name, state, encoded);
        BinaryNode iq = AppStateSyncQuery.buildPatchUpload(
            iqIdSupplier.get(), name, state.version(), built.patch());
        return iqSender.send(iq).thenCompose(resp -> {
            if (!"error".equals(resp.attr("type"))) {
                stateStore.save(name, built.newState());
                LOG.debug("App-state write {} -> version {}", name.wire, built.newState().version());
                return CompletableFuture.completedFuture(resp);
            }
            if (!retried && isConflict(resp)) {
                LOG.debug("App-state write {} conflicted, resyncing and retrying", name.wire);
                return sync(name).thenCompose(ignored -> upload(name, pending, true));
            }
            return CompletableFuture.failedFuture(new IllegalStateException(
                "app-state write rejected for " + name.wire + ": " + resp));
        });
    }

    private static boolean isConflict(BinaryNode resp) {
        BinaryNode error = resp.child("error");
        if (error == null) return false;
        String code = error.attr("code");
        return "409".equals(code) || "conflict".equals(error.attr("text"));
    }
}
