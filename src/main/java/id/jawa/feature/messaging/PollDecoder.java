package id.jawa.feature.messaging;

import id.jawa.proto.Wa;

import java.util.ArrayList;
import java.util.List;

/**
 * Poll vote encryption helpers backed by {@link MessageSecretCrypto}.
 *
 * <p>The encrypted vote plaintext is a {@code PollVoteMessage} protobuf whose
 * selected options are SHA-256 hashes of the option names.</p>
 */
public final class PollDecoder {

    private PollDecoder() {}

    public static List<byte[]> hashOptions(List<String> optionNames) {
        return MessageSecretCrypto.hashPollOptions(optionNames);
    }

    public static Wa.Message.PollVoteMessage decryptVoteMessage(
            byte[] encPayload, byte[] encIv, byte[] messageSecret,
            String pollMsgId, String pollSenderJid, String voterJid) {
        return MessageSecretCrypto.decryptPollVote(messageSecret, pollMsgId,
            pollSenderJid, voterJid, encPayload, encIv);
    }

    /** Decrypts a vote and resolves option hashes to names. */
    public static List<String> decryptVote(byte[] encPayload, byte[] encIv,
                                           byte[] messageSecret,
                                           String pollMsgId,
                                           String pollSenderJid,
                                           String voterJid,
                                           List<String> originalOptions) {
        Wa.Message.PollVoteMessage vote = decryptVoteMessage(encPayload, encIv,
            messageSecret, pollMsgId, pollSenderJid, voterJid);
        List<byte[]> hashes = new ArrayList<>();
        for (var hash : vote.getSelectedOptionsList()) hashes.add(hash.toByteArray());
        return MessageSecretCrypto.resolvePollOptions(hashes, originalOptions);
    }

    public static MessageSecretCrypto.Encrypted encryptVote(
            byte[] messageSecret, String pollMsgId, String pollSenderJid,
            String voterJid, List<String> selectedOptionNames) {
        return MessageSecretCrypto.encryptPollVote(messageSecret, pollMsgId,
            pollSenderJid, voterJid, selectedOptionNames);
    }
}
