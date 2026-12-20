package id.jawa.domain.model;

/**
 * One voter on a newsletter poll option.
 *
 * @param id Voter identity JID as returned by MEX (may be a LID)
 * @param voteTime Epoch seconds of the vote, 0 when unknown
 */
public record NewsletterPollVoter(
    String id,
    long voteTime
) {}
