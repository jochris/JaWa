package id.jawa.client;

import id.jawa.domain.model.Jid;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MessageOpsTest {

    @Test
    void ownDevicesUseRoutingNamespace() {
        Jid wire = MessageOps.ownWireBase(Jid.parse("999@lid"), "999@lid",
            "628111@s.whatsapp.net", "628222:16@s.whatsapp.net", "999@lid");
        assertThat(wire.user()).isEqualTo("628222");
        assertThat(wire.server()).isEqualTo(Jid.SERVER_WHATSAPP);
    }

    @Test
    void ownDevicesStayLidForLidRouting() {
        Jid wire = MessageOps.ownWireBase(Jid.parse("999@lid"), "999@lid",
            "888@lid", "628222@s.whatsapp.net", "999@lid");
        assertThat(wire.user()).isEqualTo("999");
        assertThat(wire.server()).isEqualTo(Jid.SERVER_LID);
    }

    @Test
    void otherDevicesAreNotOwnWire() {
        assertThat(MessageOps.ownWireBase(Jid.parse("888@lid"), "999@lid",
            "628111@s.whatsapp.net", "628222@s.whatsapp.net", "999@lid")).isNull();
    }
}
