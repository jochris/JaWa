package id.jawa.feature.messaging;

import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.Jid;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MessageSenderTest {

    @Test
    void ownIdentityIsNamespaceAware() {
        AuthCreds creds = new AuthCreds();
        creds.meJid = "628222:16@s.whatsapp.net";
        creds.meLid = "999:16@lid";
        assertThat(MessageSender.isOwnIdentity(Jid.parse("628222:0@s.whatsapp.net"), creds)).isTrue();
        assertThat(MessageSender.isOwnIdentity(Jid.parse("999:0@lid"), creds)).isTrue();
        assertThat(MessageSender.isOwnIdentity(Jid.parse("628222:0@lid"), creds)).isFalse();
        assertThat(MessageSender.isOwnIdentity(Jid.parse("999:0@s.whatsapp.net"), creds)).isFalse();
    }
}
