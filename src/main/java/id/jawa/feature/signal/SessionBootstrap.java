package id.jawa.feature.signal;


import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.Jid;
import id.jawa.protocol.crypto.Curve25519;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.whispersystems.libsignal.InvalidKeyException;
import org.whispersystems.libsignal.SessionBuilder;
import org.whispersystems.libsignal.SignalProtocolAddress;
import org.whispersystems.libsignal.UntrustedIdentityException;

import java.util.ArrayList;
import java.util.List;

/**
 * Utility for bulk installing Signal sessions from fetched pre-key bundles.
 */
public final class SessionBootstrap {

    private static final Logger LOG = LoggerFactory.getLogger(SessionBootstrap.class);

    private SessionBootstrap() {}

    public static List<SignalProtocolAddress> installAll(JaWaProtocolStore store,
                                                         List<PreKeyBundleFetcher.FetchedBundle> bundles) {
        return installAll(store, null, bundles);
    }

    public static List<SignalProtocolAddress> installAll(JaWaProtocolStore store,
                                                         AuthCreds creds,
                                                         List<PreKeyBundleFetcher.FetchedBundle> bundles) {
        List<SignalProtocolAddress> ok = new ArrayList<>();
        for (var fb : bundles) {
            SignalProtocolAddress addr = addressFor(fb.address());
            try {
                installPq(store, creds, fb, ok);
            } catch (RuntimeException e) {
                LOG.warn("Failed to install PQ session for {}: {}", addr, e.toString());
            }
            try {
                if (creds != null && Jid.SERVER_LID.equals(fb.address().server())
                        && store.containsSession(addr)) {
                    continue;
                }
                SessionBuilder builder = new SessionBuilder(store, addr);
                builder.process(fb.bundle());
                ok.add(addr);
                LOG.debug("Session installed for {}", addr);
            } catch (InvalidKeyException | UntrustedIdentityException
                     | IllegalArgumentException e) {
                LOG.warn("Failed to install session for {}: {}", addr, e.toString());
            }
        }
        return ok;
    }

    private static void installPq(JaWaProtocolStore store, AuthCreds creds,
                                  PreKeyBundleFetcher.FetchedBundle fb,
                                  List<SignalProtocolAddress> ok) {
        if (creds == null || !fb.hasKyberPreKey()
                || !Jid.SERVER_LID.equals(fb.address().server())
                || store.sessionStorage() == null
                || PqxdhSession.hasSession(store.sessionStorage(), fb.address())) {
            return;
        }
        var bundle = fb.bundle();
        PqxdhSession.installOutgoing(store.sessionStorage(), creds, fb.address(),
            new PqxdhSession.RemoteBundle(
                bundle.getRegistrationId(),
                Curve25519.stripType(bundle.getIdentityKey().serialize()),
                bundle.getSignedPreKeyId(),
                Curve25519.stripType(bundle.getSignedPreKey().serialize()),
                bundle.getSignedPreKeySignature(),
                null, null,
                fb.kyberPreKeyId(), fb.kyberPreKey(),
                fb.kyberPreKeySignature()));
        ok.add(PqxdhSession.addressFor(fb.address()));
        LOG.debug("PQXDH session installed for {}", fb.address());
    }

    public static SignalProtocolAddress addressFor(Jid jid) {
        return new SignalProtocolAddress(jid.user(), jid.device());
    }
}
