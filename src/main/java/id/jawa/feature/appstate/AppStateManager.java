package id.jawa.feature.appstate;

import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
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

    private final FileAppStateKeyStorage keyStorage;
    private final AppStateProcessor processor;
    private final AppStateStateStore stateStore;
    private final IqSender iqSender;
    private final Supplier<String> iqIdSupplier;

    public AppStateManager(FileAppStateKeyStorage keyStorage, AppStateProcessor processor,
                           AppStateStateStore stateStore, IqSender iqSender,
                           Supplier<String> iqIdSupplier) {
        this.keyStorage = keyStorage;
        this.processor = processor;
        this.stateStore = stateStore;
        this.iqSender = iqSender;
        this.iqIdSupplier = iqIdSupplier;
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
            try {
                AppStateCollectionState current = state;
                if (list.snapshot() != null) {
                    AppStateProcessor.Applied applied = processor.applySnapshot(name, list.snapshot());
                    current = applied.state();
                    seen.addAll(applied.mutations());
                } else if (list.externalSnapshot() != null && current == null) {
                    return CompletableFuture.failedFuture(new IllegalStateException(
                        "external app-state snapshot download not supported yet for " + name.wire));
                }
                if (current == null) current = AppStateCollectionState.empty();
                for (Wa.SyncdPatch patch : list.patches()) {
                    if (patch.getVersion().getVersion() <= current.version()) continue;
                    AppStateProcessor.Applied applied = processor.applyPatch(name, current, patch);
                    current = applied.state();
                    seen.addAll(applied.mutations());
                }
                stateStore.save(name, current);
                LOG.debug("App-state sync {} -> version {} ({} mutation(s) this round)",
                    name.wire, current.version(), seen.size());
            } catch (RuntimeException e) {
                return CompletableFuture.failedFuture(e);
            }
            if (list.hasMorePatches() && round + 1 < MAX_SYNC_ROUNDS) {
                return syncRound(name, seen, round + 1);
            }
            return CompletableFuture.completedFuture(seen);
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
