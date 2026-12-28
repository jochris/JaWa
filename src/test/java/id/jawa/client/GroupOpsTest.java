package id.jawa.client;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GroupOpsTest {

    @Test
    void normalizeCreateParticipantsDropsOwnAndDeviceSuffix() {
        List<String> own = List.of(
            "6281200000000@s.whatsapp.net", "159494432633032@lid");
        List<String> participants = List.of(
            "6281200000000:16@s.whatsapp.net",
            "159494432633032@lid",
            "6281300000000:4@s.whatsapp.net",
            "6281300000000@s.whatsapp.net");
        assertThat(GroupOps.normalizeCreateParticipants(participants, own))
            .containsExactly("6281300000000@s.whatsapp.net");
    }
}
