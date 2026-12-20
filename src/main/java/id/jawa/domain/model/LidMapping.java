package id.jawa.domain.model;

/**
 * Persisted bidirectional identity mapping between a LID and phone-number JID.
 *
 * @param lid bare LID JID
 * @param pn bare phone-number JID
 * @param source provenance of the mapping
 * @param updatedAt epoch seconds when the mapping was last confirmed
 */
public record LidMapping(String lid, String pn, Source source, long updatedAt) {
    public enum Source {
        MANUAL(true),
        USYNC(true),
        BLOCKLIST(true),
        SELF(true),
        SERVER_NOTIFICATION(true),
        HISTORY_SYNC(true),
        AUTHENTICATED_MESSAGE(false),
        UNTRUSTED_STANZA(false);

        private final boolean authoritative;

        Source(boolean authoritative) { this.authoritative = authoritative; }

        public boolean authoritative() { return authoritative; }
    }
}
