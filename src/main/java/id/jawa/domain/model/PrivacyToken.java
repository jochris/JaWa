package id.jawa.domain.model;

import java.util.Arrays;

/**
 * Trusted-contact privacy token (tctoken) state for one contact.
 * The token bytes are opaque server-issued data. A record with an empty token
 * is a sender-side placeholder recording the last issuance bucket.
 *
 * @param jid storage JID, preferring the contact LID when known
 * @param token opaque token bytes, possibly empty for a placeholder
 * @param timestamp epoch seconds of the received token
 * @param senderTimestamp epoch seconds of the last local issuance request
 */
public record PrivacyToken(String jid, byte[] token, long timestamp, long senderTimestamp) {
    public PrivacyToken {
        token = token == null ? new byte[0] : Arrays.copyOf(token, token.length);
    }

    @Override public byte[] token() { return Arrays.copyOf(token, token.length); }

    public boolean hasToken() { return token.length > 0; }
}
