package id.jawa.feature.messaging;

import id.jawa.feature.appstate.AppStateActions;
import id.jawa.proto.Wa;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BroadcastListsTest {

    @Test
    void normalizesListAndRecipients() {
        assertThat(BroadcastLists.normalizeListJid("12345"))
            .isEqualTo("12345@broadcast");
        assertThat(BroadcastLists.normalizeRecipients(List.of(
            "6281", "6281@s.whatsapp.net", "6282:3@s.whatsapp.net",
            "999@lid"))).containsExactly(
            "6281@s.whatsapp.net", "6282@s.whatsapp.net", "999@lid");
        assertThatThrownBy(() -> BroadcastLists.normalizeListJid("status@broadcast"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BroadcastLists.normalizeRecipients(List.of()))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BroadcastLists.normalizeRecipients(
            List.of("123@g.us"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void buildsAppStateAction() {
        AppStateActions.Pending pending = AppStateActions.broadcastList(
            "12345@broadcast", "Promo",
            List.of("6281@s.whatsapp.net", "999@lid"), false);
        assertThat(pending.index()).containsExactly(
            "business_broadcast_list", "12345@broadcast");
        Wa.SyncActionValue.BusinessBroadcastListAction action =
            pending.value().getBusinessBroadcastListAction();
        assertThat(action.getListName()).isEqualTo("Promo");
        assertThat(action.getParticipantsList()).hasSize(2);
        assertThat(action.getParticipants(0).getPnJid())
            .isEqualTo("6281@s.whatsapp.net");
        assertThat(action.getParticipants(1).getLidJid()).isEqualTo("999@lid");
    }
}
