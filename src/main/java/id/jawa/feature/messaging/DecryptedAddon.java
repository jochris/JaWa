package id.jawa.feature.messaging;

import id.jawa.proto.Wa;

import java.util.List;

/**
 * Decrypted encrypted add-on targeting an earlier message.
 *
 * <p>Exactly one payload group is populated per {@link Kind}: poll votes fill
 * {@code selectedOptions}/{@code selectedOptionHashes}, reactions fill
 * {@code reaction}, comments and edits fill {@code message}, and event
 * responses fill {@code eventResponse}.</p>
 */
public record DecryptedAddon(Kind kind, String targetChatJid, String targetSenderJid,
                             String targetMsgId, List<String> selectedOptions,
                             List<String> selectedOptionHashes,
                             Wa.Message.ReactionMessage reaction,
                             Wa.Message message,
                             Wa.Message.EventResponseMessage eventResponse) {

    public enum Kind {
        POLL_VOTE, ENC_REACTION, ENC_COMMENT, EVENT_RESPONSE,
        MESSAGE_EDIT, EVENT_EDIT
    }

    public DecryptedAddon {
        selectedOptions = selectedOptions == null ? List.of()
            : List.copyOf(selectedOptions);
        selectedOptionHashes = selectedOptionHashes == null ? List.of()
            : List.copyOf(selectedOptionHashes);
    }

    static DecryptedAddon pollVote(String chat, String sender, String msgId,
                                   List<String> options, List<String> hashes) {
        return new DecryptedAddon(Kind.POLL_VOTE, chat, sender, msgId,
            options, hashes, null, null, null);
    }

    static DecryptedAddon reaction(String chat, String sender, String msgId,
                                   Wa.Message.ReactionMessage reaction) {
        return new DecryptedAddon(Kind.ENC_REACTION, chat, sender, msgId,
            List.of(), List.of(), reaction, null, null);
    }

    static DecryptedAddon message(Kind kind, String chat, String sender,
                                  String msgId, Wa.Message message) {
        return new DecryptedAddon(kind, chat, sender, msgId,
            List.of(), List.of(), null, message, null);
    }

    static DecryptedAddon eventResponse(String chat, String sender, String msgId,
                                        Wa.Message.EventResponseMessage response) {
        return new DecryptedAddon(Kind.EVENT_RESPONSE, chat, sender, msgId,
            List.of(), List.of(), null, null, response);
    }
}
