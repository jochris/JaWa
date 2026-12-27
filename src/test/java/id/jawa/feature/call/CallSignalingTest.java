package id.jawa.feature.call;

import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CallSignalingTest {

    @Test
    void offerChildOrderAndParse() {
        BinaryNode enc = new BinaryNode("enc",
            Map.of("v", "2", "type", "msg", "count", "0"), new byte[]{1, 2, 3});
        BinaryNode stanza = CallSignaling.offer("stanza1", "123@lid",
            "ABC123", "456:16@lid", false, null, enc, null);
        BinaryNode offer = stanza.child("offer");
        assertThat(offer.childrenList()).extracting(BinaryNode::tag)
            .containsExactly("audio", "audio", "net", "capability", "enc", "encopt");
        assertThat(offer.children("audio")).extracting(n -> n.attr("rate"))
            .containsExactly("8000", "16000");

        BinaryNode inbound = new BinaryNode("call", Map.of(
            "from", "456:16@lid", "id", "stanza1", "t", "1798387721"),
            List.of(offer));
        CallSignaling.Event event = CallSignaling.parse(inbound);
        assertThat(event.kind()).isEqualTo(CallSignaling.Kind.OFFER);
        assertThat(event.callId()).isEqualTo("ABC123");
        assertThat(event.creator()).isEqualTo("456:16@lid");
        assertThat(event.video()).isFalse();
        assertThat(event.audioRates()).containsExactly(8000, 16000);

        BinaryNode receipt = CallSignaling.offerReceipt(event);
        assertThat(receipt.tag()).isEqualTo("receipt");
        assertThat(receipt.attr("id")).isEqualTo("stanza1");
        assertThat(receipt.child("offer").attr("call-id")).isEqualTo("ABC123");
    }

    @Test
    void videoOfferAndAccept() {
        BinaryNode enc = new BinaryNode("enc",
            Map.of("v", "2", "type", "pkmsg", "count", "0"), new byte[]{9});
        BinaryNode stanza = CallSignaling.offer("s2", "123@lid",
            "DEF456", "456:16@lid", true, new byte[]{7}, enc, new byte[]{8});
        BinaryNode offer = stanza.child("offer");
        assertThat(offer.childrenList()).extracting(BinaryNode::tag)
            .containsExactly("privacy", "audio", "audio", "video", "net",
                "capability", "enc", "encopt", "device-identity");

        BinaryNode accept = CallSignaling.accept("s3", "456@lid",
            "DEF456", "456:16@lid", true).child("accept");
        assertThat(accept.childrenList()).extracting(BinaryNode::tag)
            .containsExactly("audio", "video", "net", "encopt", "capability");
        assertThat(accept.child("audio").attr("rate")).isEqualTo("8000");
    }

    @Test
    void preacceptRejectTerminateMute() {
        BinaryNode preaccept = CallSignaling.preaccept("s4", "456@lid",
            "ABC123", "456:16@lid", false).child("preaccept");
        assertThat(preaccept.childrenList()).extracting(BinaryNode::tag)
            .containsExactly("audio", "encopt", "capability");

        BinaryNode reject = CallSignaling.reject("s5", "456@lid",
            "ABC123", "456:16@lid");
        assertThat(reject.child("reject").attr("call-id")).isEqualTo("ABC123");

        BinaryNode terminate = CallSignaling.terminate("s6", "456@lid",
            "ABC123", "456:16@lid", "timeout");
        assertThat(terminate.child("terminate").attr("reason")).isEqualTo("timeout");

        BinaryNode mute = CallSignaling.mute("s7", "456@lid",
            "ABC123", "456:16@lid", true);
        assertThat(mute.child("mute_v2").attr("mute-state")).isEqualTo("1");

        BinaryNode heartbeat = CallSignaling.heartbeat("s8", "ABC123", "456:16@lid");
        assertThat(heartbeat.attr("to")).isEqualTo("ABC123@call");
    }

    @Test
    void callKeyMessageRoundtrip() {
        byte[] key = CallSignaling.newCallKey();
        assertThat(key).hasSize(32);
        assertThat(CallSignaling.extractCallKey(
            CallSignaling.callKeyMessage(key))).isEqualTo(key);
        assertThat(CallSignaling.newCallId()).hasSize(32);
    }

    @Test
    void parseTerminateAndUnknown() {
        BinaryNode stanza = new BinaryNode("call", Map.of(
            "from", "456@lid", "id", "s9", "t", "1798387721"),
            List.of(new BinaryNode("terminate", Map.of(
                "call-id", "ABC123", "call-creator", "456:16@lid",
                "reason", "rejected"), null)));
        CallSignaling.Event event = CallSignaling.parse(stanza);
        assertThat(event.kind()).isEqualTo(CallSignaling.Kind.TERMINATE);
        assertThat(event.reason()).isEqualTo("rejected");

        BinaryNode unknown = new BinaryNode("call", Map.of("from", "456@lid"),
            List.of(new BinaryNode("whatever", Map.of(), null)));
        assertThat(CallSignaling.parse(unknown)).isNull();
    }
}
