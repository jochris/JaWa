package id.jawa.client;

import id.jawa.domain.model.Jid;
import id.jawa.domain.store.FileAuthStore;
import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;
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
    void iqFailsFastWhenNotConnected(@TempDir Path dir) {
        JaWaClient client = new JaWaClient(new FileAuthStore(dir.resolve("s")));
        var future = client.sendIqAsync(new BinaryNode("iq",
            Map.of("id", "x1", "type", "get"), null));
        assertThat(future).isCompletedExceptionally();
        assertThat(client.pendingIqResults).isEmpty();
    }

    @Test
    void otherDevicesAreNotOwnWire() {
        assertThat(MessageOps.ownWireBase(Jid.parse("888@lid"), "999@lid",
            "628111@s.whatsapp.net", "628222@s.whatsapp.net", "999@lid")).isNull();
    }
}
