package id.jawa.client;

import id.jawa.domain.model.DeviceInfo;
import id.jawa.domain.model.Jid;
import id.jawa.domain.model.LidMapping;
import id.jawa.feature.identity.IdentityManager;
import id.jawa.feature.messaging.UsyncQuery;
import id.jawa.feature.username.Usernames;
import id.jawa.feature.signal.PqxdhSession;
import id.jawa.feature.signal.PreKeyBundleFetcher;
import id.jawa.feature.signal.SessionBootstrap;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.crypto.Bytes;
import org.whispersystems.libsignal.SignalProtocolAddress;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

final class IdentityOps {

    private final JaWaClient c;

    IdentityOps(JaWaClient c) {
        this.c = c;
    }

    /** Own bare identity forms (PN first, then LID when known). */
    public List<String> ownJids() {
        LinkedHashSet<String> own = new LinkedHashSet<>();
        if (c.creds != null) {
            String pn = IdentityManager.bare(c.creds.meJid);
            String lid = IdentityManager.bare(c.creds.meLid);
            if (pn != null) own.add(pn);
            if (lid != null) own.add(lid);
        }
        return List.copyOf(own);
    }

    String ownJidFor(String peerJid) {
        List<String> own = ownJids();
        if (own.isEmpty()) return null;
        boolean peerLid = IdentityManager.isLid(peerJid);
        for (String candidate : own) {
            if (IdentityManager.isLid(candidate) == peerLid) return candidate;
        }
        return own.get(0);
    }

    boolean isOwnSender(String senderJid) {
        String bare = IdentityManager.bare(senderJid);
        return bare != null && ownJids().contains(bare);
    }

    /** Manually registers an authoritative LID to PN mapping. */
    public boolean learnLidMapping(String lid, String pn) {
        return learnLidMapping(lid, pn, LidMapping.Source.MANUAL);
    }

    public Optional<String> pnForLid(String lid) { return c.identityManager.pnForLid(lid); }

    public Optional<String> lidForPn(String pn) { return c.identityManager.lidForPn(pn); }

    boolean learnLidMapping(String lid, String pn, LidMapping.Source source) {
        boolean learned = c.identityManager.learnLidMapping(lid, pn, source);
        if (learned) syncLegacyLidMap();
        return learned;
    }

    boolean learnIdentityPair(String a, String b, LidMapping.Source source) {
        boolean learned = c.identityManager.learnPair(a, b, source);
        if (learned) syncLegacyLidMap();
        return learned;
    }

    void syncLegacyLidMap() {
        JaWaClient.LID_TO_PN_MAP.clear();
        JaWaClient.LID_TO_PN_MAP.putAll(c.identityManager.lidToPnSnapshot());
    }

    boolean isOwnJid(String jid) {
        if (c.creds == null || jid == null) return false;
        String bare = IdentityManager.bare(jid);
        return bare != null && (bare.equals(IdentityManager.bare(c.creds.meJid))
            || bare.equals(IdentityManager.bare(c.creds.meLid)));
    }

    public CompletableFuture<Usernames.Info> getUsername() {
        return c.connectionOps.sendMexQuery(Usernames.QUERY_GET, "{}")
            .thenApply(Usernames::parseInfo);
    }

    public CompletableFuture<Usernames.Availability> checkUsernameAvailability(
            String username) {
        String normalized;
        try {
            normalized = Usernames.requireValid(username);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return c.connectionOps.sendMexQuery(Usernames.QUERY_CHECK,
            Usernames.checkVars(normalized, c.usernameSessionId))
            .thenApply(Usernames::parseAvailability);
    }

    public CompletableFuture<Void> setUsername(String username) {
        String normalized;
        try {
            normalized = Usernames.requireValid(username);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return getUsername().thenCompose(info -> c.connectionOps.sendMexQuery(
                Usernames.QUERY_SET,
                Usernames.setVars(normalized,
                    "RESERVED".equals(info.state()), c.usernameSessionId))
            .thenApply(json -> {
                if (!Usernames.parseSuccess(json, "xwa2_username_set")) {
                    throw new IllegalStateException("Failed to set username");
                }
                return null;
            }));
    }

    public CompletableFuture<Void> removeUsername() {
        return c.connectionOps.sendMexQuery(Usernames.QUERY_SET, "{}").thenApply(json -> {
            if (!Usernames.parseSuccess(json, "xwa2_username_set")) {
                throw new IllegalStateException("Failed to remove username");
            }
            return null;
        });
    }

    public CompletableFuture<Void> setUsernameKey(String key) {
        if (!Usernames.isValidKey(key)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "Invalid username key, expected 4 digits or 6 uppercase letters and digits"));
        }
        return c.connectionOps.sendMexQuery(Usernames.QUERY_KEY_SET, Usernames.keyVars(key))
            .thenApply(json -> {
                if (!Usernames.parseSuccess(json, "xwa2_username_pin_set")) {
                    throw new IllegalStateException("Failed to set username key");
                }
                return null;
            });
    }

    public CompletableFuture<Void> removeUsernameKey() {
        return c.connectionOps.sendMexQuery(Usernames.QUERY_KEY_SET, Usernames.keyVars(null))
            .thenApply(json -> {
                if (!Usernames.parseSuccess(json, "xwa2_username_pin_set")) {
                    throw new IllegalStateException("Failed to remove username key");
                }
                return null;
            });
    }

    public CompletableFuture<Map<String, String>> fetchUsernames(
            Collection<String> jids) {
        BinaryNode query = Usernames.buildFetchQuery(c.connectionOps.newIqId(), c.connectionOps.newIqId(), jids);
        return c.connectionOps.sendIqAsync(query).thenApply(resp -> {
            Map<String, String> usernames = Usernames.parseFetchResult(resp);
            usernames.forEach((jid, username) -> {
                if (username != null) c.knownUsernames.put(jid, username);
            });
            return usernames;
        });
    }

    public CompletableFuture<Usernames.Resolved> resolveUsername(
            String username) {
        return resolveUsername(username, null);
    }

    public CompletableFuture<Usernames.Resolved> resolveUsername(
            String username, String key) {
        String normalized = Usernames.normalize(username);
        BinaryNode query = Usernames.buildResolveQuery(c.connectionOps.newIqId(), c.connectionOps.newIqId(),
            normalized, key);
        return c.connectionOps.sendIqAsync(query).thenApply(resp -> {
            Usernames.Resolved resolved =
                Usernames.parseResolveResult(resp, normalized);
            if (resolved != null && resolved.lid() != null) {
                c.knownUsernames.put(resolved.lid(), resolved.username());
            }
            return resolved;
        });
    }

    public Optional<String> knownUsername(String jid) {
        return Optional.ofNullable(c.knownUsernames.get(jid));
    }

    static int countOwnDevices(List<String> deviceJids, String ownUser) {
        int n = 0;
        for (String dj : deviceJids) {
            Jid j = Jid.parse(dj);
            if (j != null && ownUser.equals(j.user())) n++;
        }
        return n;
    }

    boolean isOwnCurrentDevice(Jid jid) {
        if (c.creds == null || jid == null) return false;
        Jid me = Jid.parse(c.creds.meJid);
        if (me != null && jid.user().equals(me.user())
                && jid.device() == me.device()
                && Jid.SERVER_WHATSAPP.equals(jid.server())) return true;
        Jid lid = Jid.parse(c.creds.meLid);
        return lid != null && jid.user().equals(lid.user())
            && jid.device() == lid.device()
            && Jid.SERVER_LID.equals(jid.server());
    }

    public CompletableFuture<List<SignalProtocolAddress>>
            fetchBundlesAndInstallSessions(List<String> deviceJids) {
        List<String> missing = new ArrayList<>();
        for (String dj : deviceJids) {
            Jid j = Jid.parse(dj);
            if (j == null) continue;
            if (isOwnCurrentDevice(j)) continue;
            SignalProtocolAddress addr = SessionBootstrap.addressFor(j);
            boolean pqMissing = Jid.SERVER_LID.equals(j.server())
                && c.sessionStorage != null
                && !PqxdhSession.hasSession(c.sessionStorage, j);
            if (!c.protocolStore.containsSession(addr) || pqMissing) {
                missing.add(dj);
            }
        }
        if (missing.isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        if (missing.size() <= 40) {
            String iqId = c.connectionOps.newIqId();
            BinaryNode q = PreKeyBundleFetcher.buildFetchStanza(iqId, missing);
            JaWaClient.LOG.debug("Sent pre-key fetch IQ id={} for {} devices", iqId, missing.size());
            return c.connectionOps.sendIqAsync(q).thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("Pre-key fetch failed: " + resp);
                }
                var bundles = PreKeyBundleFetcher.parseResponse(resp);
                JaWaClient.LOG.debug("Parsed {} bundles", bundles.size());
                return SessionBootstrap.installAll(c.protocolStore, c.creds, bundles);
            });
        }
        int batchSize = 40;
        List<CompletableFuture<List<SignalProtocolAddress>>> futures = new ArrayList<>();
        for (int i = 0; i < missing.size(); i += batchSize) {
            List<String> chunk = missing.subList(i, Math.min(i + batchSize, missing.size()));
            String iqId = c.connectionOps.newIqId();
            BinaryNode q = PreKeyBundleFetcher.buildFetchStanza(iqId, chunk);
            futures.add(c.connectionOps.sendIqAsync(q).thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("Pre-key fetch failed: " + resp);
                }
                var bundles = PreKeyBundleFetcher.parseResponse(resp);
                return SessionBootstrap.installAll(c.protocolStore, c.creds, bundles);
            }));
        }
        return CompletableFuture.allOf(futures.toArray(new CompletableFuture<?>[0]))
            .thenApply(v -> {
                List<SignalProtocolAddress> result = new ArrayList<>();
                for (var f : futures) {
                    result.addAll(f.join());
                }
                return result;
            });
    }

    String ownBareJid() {
        if (c.creds == null || c.creds.meJid == null) return null;
        Jid jid = Jid.parse(c.creds.meJid);
        return jid == null ? c.creds.meJid : jid.user() + "@" + jid.server();
    }

    public CompletableFuture<List<SignalProtocolAddress>>
            bootstrapSessions(String targetUser) {
        return queryDevices(List.of(targetUser))
            .thenCompose(devicesMap -> {
                var devices = devicesMap.getOrDefault(targetUser, List.of());
                if (devices.isEmpty()) {
                    List<SignalProtocolAddress> empty = List.of();
                    return CompletableFuture.completedFuture(empty);
                }
                Jid base = Jid.parse(targetUser);
                String user = base.user();
                String server = base.server();
                List<String> deviceJids = new ArrayList<>(devices.size());
                for (var d : devices) deviceJids.add(d.asJid(user, server).asString());
                return fetchBundlesAndInstallSessions(deviceJids);
            });
    }

    public CompletableFuture<Optional<String>> fetchLidForPn(String pn) {
        var cached = c.identityManager.lidForPn(pn);
        if (cached.isPresent()) return CompletableFuture.completedFuture(cached);
        return queryDevices(List.of(pn), true)
            .thenApply(devices -> c.identityManager.lidForPn(pn));
    }

    public CompletableFuture<Map<String, List<DeviceInfo>>>
            queryDevices(Collection<String> targetJids) {
        return queryDevices(targetJids, false);
    }

    CompletableFuture<Map<String, List<DeviceInfo>>>
            queryDevices(Collection<String> targetJids, boolean forceRefresh) {
        Map<String, List<DeviceInfo>> result = new HashMap<>();
        List<String> missing = new ArrayList<>();
        for (String tj : targetJids) {
            var cached = forceRefresh ? null : c.deviceCache.get(tj);
            if (cached != null) {
                result.put(tj, cached);
            } else {
                missing.add(tj);
            }
        }
        if (missing.isEmpty()) {
            return CompletableFuture.completedFuture(result);
        }
        String iqId = c.connectionOps.newIqId();
        String sid = "jawa-" + Bytes.toHex(Bytes.random(4));
        BinaryNode q = UsyncQuery.buildDeviceListQuery(iqId, sid, missing);
        JaWaClient.LOG.debug("Sent USync device-list query id={} sid={} for {}", iqId, sid, missing);
        return c.connectionOps.sendIqAsync(q).thenApply(resp -> {
            JaWaClient.LOG.debug("USync response: {}", resp);
            UsyncQuery.parseLidMappings(resp).forEach((lid, pn) ->
                learnLidMapping(lid, pn, LidMapping.Source.USYNC));
            var parsed = UsyncQuery.parseDeviceListResult(resp);
            for (var entry : parsed.entrySet()) {
                c.deviceCache.put(entry.getKey(), entry.getValue());
                result.put(entry.getKey(), entry.getValue());
            }
            return result;
        });
    }
}
