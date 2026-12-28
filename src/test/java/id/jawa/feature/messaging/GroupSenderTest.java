package id.jawa.feature.messaging;

import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.store.InMemorySenderKeyStore;
import id.jawa.feature.signal.JaWaProtocolStore;
import org.junit.jupiter.api.Test;
import org.whispersystems.libsignal.SignalProtocolAddress;
import org.whispersystems.libsignal.groups.SenderKeyName;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GroupSenderTest {

    private static final String GROUP = "120207000000000000@g.us";

    @Test
    void rotateOwnSenderKeyDeletesRecord() {
        AuthCreds creds = AuthCreds.generate();
        creds.meJid = "628999:4@s.whatsapp.net";
        creds.meLid = "123456:4@lid";
        InMemorySenderKeyStore store = new InMemorySenderKeyStore();
        GroupSender.withFreshSenderKeyDistribution(store, creds, GROUP, false,
            MessageEncoder.text("halo"));
        SenderKeyName name = new SenderKeyName(GROUP,
            new SignalProtocolAddress("628999", 4));
        assertThat(store.isEmpty(name)).isFalse();
        GroupSender.rotateOwnSenderKey(store, creds, GROUP);
        assertThat(store.isEmpty(name)).isTrue();
    }

    @Test
    void stanzaNotBuiltWhenEverySkdmFails() {
        AuthCreds creds = AuthCreds.generate();
        creds.meJid = "628999:4@s.whatsapp.net";
        assertThatThrownBy(() -> GroupSender.buildStanza(
            new JaWaProtocolStore(creds), new InMemorySenderKeyStore(), creds,
            "M1", GROUP, List.of("628111:2@s.whatsapp.net"),
            MessageEncoder.text("halo")))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("SKDM");
    }
}
