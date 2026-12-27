package id.jawa.feature.scheduled;

import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScheduledMessagesTest {

    @Test
    void encryptDecryptRoundTrip() {
        ScheduledMessages.Prepared prepared =
            ScheduledMessages.encrypt(MessageEncoder.text("halo nanti"));
        assertTrue(prepared.wrapped().hasConditionalRevealMessage());
        assertEquals(
            Wa.Message.ConditionalRevealMessage.ConditionalRevealMessageType
                .SCHEDULED_MESSAGE,
            prepared.wrapped().getConditionalRevealMessage()
                .getConditionalRevealMessageType());
        assertEquals(prepared.revealKeyId(),
            prepared.wrapped().getConditionalRevealMessage().getRevealKeyId());
        Wa.Message inner = ScheduledMessages.decrypt(
            prepared.wrapped().getConditionalRevealMessage(),
            prepared.revealKey(), null);
        assertEquals("halo nanti", inner.getConversation());
        assertArrayEquals(prepared.messageSecret(),
            inner.getMessageContextInfo().getMessageSecret().toByteArray());
    }

    @Test
    void decryptRejectsWrongKey() {
        ScheduledMessages.Prepared prepared =
            ScheduledMessages.encrypt(MessageEncoder.text("rahasia"));
        assertThrows(IllegalStateException.class, () ->
            ScheduledMessages.decrypt(
                prepared.wrapped().getConditionalRevealMessage(),
                new byte[32], null));
    }

    @Test
    void metaNodeRoundTripAndUnscheduleShape() {
        byte[] key = new byte[32];
        key[0] = 7;
        BinaryNode meta = ScheduledMessages.metaNode("rkid-1", 1798377600L, key);
        BinaryNode stanza = new BinaryNode("message", Map.of(), List.of(meta));
        ScheduledMessages.Meta parsed = ScheduledMessages.parseMeta(stanza);
        assertNotNull(parsed);
        assertEquals(1798377600L, parsed.scheduledTimestamp());
        assertEquals("rkid-1", parsed.revealKeyId());
        assertArrayEquals(key, parsed.revealKey());

        BinaryNode unschedule = ScheduledMessages.metaNode("rkid-1", 0, null);
        assertEquals("scheduled_message", unschedule.attr("type"));
        assertNull(unschedule.attr("st"));
        assertEquals("rkid-1", unschedule.child("key").attr("rkid"));
        assertNull(unschedule.child("key").content());
    }

    @Test
    void unschedulableContentRejected() {
        assertNotNull(ScheduledMessages.unschedulableReason(
            MessageEncoder.text("  ")));
        assertNotNull(ScheduledMessages.unschedulableReason(
            Wa.Message.newBuilder()
                .setViewOnceMessage(Wa.Message.FutureProofMessage.newBuilder()
                    .setMessage(MessageEncoder.text("x")))
                .build()));
        assertNull(ScheduledMessages.unschedulableReason(
            MessageEncoder.text("ok")));
        assertNull(ScheduledMessages.unschedulableReason(
            Wa.Message.newBuilder()
                .setImageMessage(Wa.Message.ImageMessage.newBuilder())
                .build()));
    }

    @Test
    void decodeRevealKeyUrlSafe() {
        byte[] key = new byte[32];
        key[31] = 9;
        String encoded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(key);
        assertArrayEquals(key, ScheduledMessages.decodeRevealKey(encoded));
        assertNull(ScheduledMessages.decodeRevealKey("pendek"));
        assertNull(ScheduledMessages.decodeRevealKey(null));
    }
}
