package id.jawa.feature.payment;

import id.jawa.feature.messaging.BizNode;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.proto.Wa;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentMessagesTest {

    @Test
    void requestPaymentCarriesAmountCurrencyNoteAndExpiry() {
        Wa.Message msg = PaymentMessages.requestPayment(
            "idr", 50_000_000L, "628123@s.whatsapp.net", "Buat kopi", 1_800_000_000L);

        var request = msg.getRequestPaymentMessage();
        assertThat(request.getCurrencyCodeIso4217()).isEqualTo("IDR");
        assertThat(request.getAmount1000()).isEqualTo(50_000_000L);
        assertThat(request.getRequestFrom()).isEqualTo("628123@s.whatsapp.net");
        assertThat(request.getNoteMessage().getConversation()).isEqualTo("Buat kopi");
        assertThat(request.getExpiryTimestamp()).isEqualTo(1_800_000_000L);
        assertThat(request.getAmount().getValue()).isEqualTo(50_000_000L);
        assertThat(request.getAmount().getOffset()).isEqualTo(1000);
        assertThat(MessageReceiver.extractText(msg))
            .isEqualTo("[Payment request 50000 IDR] Buat kopi");
    }

    @Test
    void requestPaymentRejectsBadCurrencyAndAmount() {
        assertThatThrownBy(() -> PaymentMessages.requestPayment(
            "RUPIAH", 1000, "628123@s.whatsapp.net", null, 0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PaymentMessages.requestPayment(
            "IDR", 0, "628123@s.whatsapp.net", null, 0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PaymentMessages.requestPayment(
            "IDR", 1000, " ", null, 0))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sendDeclineCancelAndInviteRoundTrip() {
        Wa.MessageKey key = MessageEncoder.messageKey(
            "628123@s.whatsapp.net", null, "REQ1", false);

        Wa.Message sent = PaymentMessages.sendPayment("Sudah kubayar", key, null, null);
        assertThat(sent.getSendPaymentMessage().getRequestMessageKey().getId())
            .isEqualTo("REQ1");
        assertThat(MessageReceiver.extractText(sent))
            .isEqualTo("[Payment sent] Sudah kubayar");

        assertThat(PaymentMessages.declinePaymentRequest(key)
            .getDeclinePaymentRequestMessage().getKey().getId()).isEqualTo("REQ1");
        assertThat(PaymentMessages.cancelPaymentRequest(key)
            .getCancelPaymentRequestMessage().getKey().getId()).isEqualTo("REQ1");
        assertThat(MessageReceiver.extractText(
            PaymentMessages.declinePaymentRequest(key)))
            .isEqualTo("[Payment request declined]");

        Wa.Message invite = PaymentMessages.paymentInvite(
            Wa.Message.PaymentInviteMessage.ServiceType.UPI, 1_800_000_000L);
        assertThat(invite.getPaymentInviteMessage().getServiceType())
            .isEqualTo(Wa.Message.PaymentInviteMessage.ServiceType.UPI);
        assertThatThrownBy(() -> PaymentMessages.paymentInvite(
            Wa.Message.PaymentInviteMessage.ServiceType.UNKNOWN, 0))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void invoiceAndOrderMessages() {
        Wa.Message invoice = PaymentMessages.invoice("Tagihan Januari", "tok-123");
        assertThat(invoice.getInvoiceMessage().getToken()).isEqualTo("tok-123");
        assertThat(MessageReceiver.extractText(invoice))
            .isEqualTo("[Invoice] Tagihan Januari");
        assertThatThrownBy(() -> PaymentMessages.invoice("x", " "))
            .isInstanceOf(IllegalArgumentException.class);

        Wa.Message order = PaymentMessages.order("ORD-1", 2,
            Wa.Message.OrderMessage.OrderStatus.INQUIRY, "Mau pesan ini",
            "Kopi Susu", "628999@s.whatsapp.net", "tok-9",
            42_500_000L, "IDR", null);
        var o = order.getOrderMessage();
        assertThat(o.getOrderId()).isEqualTo("ORD-1");
        assertThat(o.getItemCount()).isEqualTo(2);
        assertThat(o.getTotalAmount1000()).isEqualTo(42_500_000L);
        assertThat(o.getSurface())
            .isEqualTo(Wa.Message.OrderMessage.OrderSurface.CATALOG);
        assertThat(MessageReceiver.extractText(order))
            .isEqualTo("[Order Kopi Susu 42500 IDR] Mau pesan ini");
    }

    private static PaymentMessages.Checkout checkout() {
        return PaymentMessages.Checkout.builder()
            .referenceId("ORD-2026-001")
            .type("physical-goods")
            .currency("IDR")
            .description("Pesanan kopi")
            .items(List.of(
                new PaymentMessages.Item("kopi-1", "Kopi \"Susu\"",
                    PaymentMessages.Amount.ofUnits(20_000), 2),
                new PaymentMessages.Item(null, "Gula",
                    PaymentMessages.Amount.ofUnits(2_500), 1)))
            .shipping(PaymentMessages.Amount.ofUnits(10_000))
            .discount(PaymentMessages.Amount.ofUnits(5_000))
            .totalAmount(PaymentMessages.Amount.ofUnits(47_500))
            .build();
    }

    @Test
    void checkoutParamsJsonIsItemisedAndEscaped() {
        PaymentMessages.Checkout checkout = checkout();
        // Subtotal derived from items: 2x20000 + 2500 = 42500.
        assertThat(checkout.subtotal().value()).isEqualTo(4_250_000L);

        String json = checkout.paramsJson();
        assertThat(json).contains("\"reference_id\":\"ORD-2026-001\"");
        assertThat(json).contains("\"type\":\"physical-goods\"");
        assertThat(json).contains("\"currency\":\"IDR\"");
        assertThat(json).contains("\"total_amount\":{\"value\":4750000,\"offset\":100}");
        assertThat(json).contains("\"retailer_id\":\"kopi-1\"");
        assertThat(json).contains("Kopi \\\"Susu\\\"");
        assertThat(json).contains("\"quantity\":2");
    }

    @Test
    void checkoutRejectsBadArithmeticAndReference() {
        assertThatThrownBy(() -> PaymentMessages.Checkout.builder()
            .referenceId("ORD-1").currency("IDR")
            .items(List.of(new PaymentMessages.Item(null, "Kopi",
                PaymentMessages.Amount.ofUnits(10_000), 1)))
            .totalAmount(PaymentMessages.Amount.ofUnits(9_000))
            .build())
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("total must equal");
        assertThatThrownBy(() -> PaymentMessages.Checkout.builder()
            .referenceId("bad ref!").currency("IDR")
            .totalAmount(PaymentMessages.Amount.ofUnits(1_000))
            .build())
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PaymentMessages.Checkout.builder()
            .referenceId("ORD-2").currency("IDR").type("services")
            .totalAmount(PaymentMessages.Amount.ofUnits(1_000))
            .build())
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void reviewAndPayAndPaymentInfoBizFlowNames() {
        Wa.Message review = PaymentMessages.reviewAndPay(
            "Silakan review pesananmu", "Astralune", checkout());
        var button = review.getInteractiveMessage().getNativeFlowMessage()
            .getButtons(0);
        assertThat(button.getName()).isEqualTo("review_and_pay");
        assertThat(button.getButtonParamsJson()).contains("ORD-2026-001");

        var biz = BizNode.buildIfNeeded(review);
        assertThat(biz).isNotNull();
        assertThat(biz.attr("native_flow_name")).isEqualTo("order_details");

        Wa.Message info = PaymentMessages.paymentInfo("Info pembayaran", null, checkout());
        assertThat(info.getInteractiveMessage().getNativeFlowMessage()
            .getButtons(0).getName()).isEqualTo("payment_info");
        assertThat(BizNode.buildIfNeeded(info).attr("native_flow_name"))
            .isEqualTo("payment_info");

        Wa.Message status = PaymentMessages.orderStatus(
            "Pesanan dikirim", null, "ORD-2026-001", "shipped", "Resi 123");
        assertThat(status.getInteractiveMessage().getNativeFlowMessage()
            .getButtons(0).getName()).isEqualTo("order_status");
        assertThat(status.getInteractiveMessage().getNativeFlowMessage()
            .getButtons(0).getButtonParamsJson())
            .contains("\"status\":\"shipped\"");
        // Order status keeps the generic mixed native-flow biz node.
        assertThat(BizNode.buildIfNeeded(status).attr("native_flow_name")).isNull();
    }

    @Test
    void splitPaymentEvenlyDistributesRemainderAndValidatesTotal() throws Exception {
        Wa.Message msg = PaymentMessages.splitPaymentEvenly(
            "split-1", 100_000L, "idr", "Makan malam",
            "628111@s.whatsapp.net",
            List.of("628222@s.whatsapp.net", "628333@s.whatsapp.net",
                "628444@s.whatsapp.net"));
        var split = msg.getSplitPaymentMessage();
        assertThat(split.getSplitId()).isEqualTo("split-1");
        assertThat(split.getTotalAmount().getValue()).isEqualTo(100_000L);
        assertThat(split.getTotalAmount().getOffset()).isEqualTo(1000);
        assertThat(split.getTotalAmount().getCurrencyCode()).isEqualTo("IDR");
        assertThat(split.getParticipantsList())
            .extracting(participant -> participant.getAmount().getValue())
            .containsExactly(33_334L, 33_333L, 33_333L);
        assertThat(split.getParticipants(0).getStatus()).isEqualTo(
            Wa.Message.SplitPaymentParticipant.SplitPaymentStatus.PENDING);
        assertThat(MessageReceiver.extractText(msg))
            .isEqualTo("[Split payment 100 IDR] Makan malam");
        assertThat(Wa.Message.parseFrom(msg.toByteArray())
            .getSplitPaymentMessage().getParticipantsCount()).isEqualTo(3);
        assertThatThrownBy(() -> PaymentMessages.splitPayment(
            "split-2", 100_000L, "IDR", null, "628111@s.whatsapp.net",
            List.of(new PaymentMessages.SplitParticipant(
                "628222@s.whatsapp.net", 40_000L, false)), 0L))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("add up");
    }

    @Test
    void splitUpdateReminderAndPaymentInfoStatus() throws Exception {
        Wa.Message update = PaymentMessages.splitPaymentUpdate(
            "split-1", "628222@s.whatsapp.net");
        assertThat(update.getSplitPaymentUpdateMessage().getParticipantJid())
            .isEqualTo("628222@s.whatsapp.net");
        assertThat(MessageReceiver.extractText(update)).contains("split-1");

        Wa.Message reminder = PaymentMessages.paymentReminder(
            "rem-1", "inst-1", "Iuran bulanan",
            Wa.Message.PaymentReminderMessage.ReminderFrequency.MONTHLY,
            Wa.Message.PaymentReminderMessage.ReminderStatus.ACTIVE,
            "nathan@upi", "628111@s.whatsapp.net",
            "628222@s.whatsapp.net", 25_000_000L, "IDR");
        var r = reminder.getPaymentReminderMessage();
        assertThat(r.getFrequency()).isEqualTo(
            Wa.Message.PaymentReminderMessage.ReminderFrequency.MONTHLY);
        assertThat(r.getStatus()).isEqualTo(
            Wa.Message.PaymentReminderMessage.ReminderStatus.ACTIVE);
        assertThat(r.getAmount().getValue()).isEqualTo(25_000_000L);
        assertThat(MessageReceiver.extractText(reminder))
            .isEqualTo("[Payment reminder 25000 IDR] Iuran bulanan");
        assertThat(Wa.Message.parseFrom(reminder.toByteArray())
            .getPaymentReminderMessage().getReminderId()).isEqualTo("rem-1");
        Wa.Message generated = PaymentMessages.paymentReminder(
            "rem-2", null, "Iuran", null, null, null,
            "628111@s.whatsapp.net", "628222@s.whatsapp.net", 0L, null);
        assertThat(generated.getPaymentReminderMessage().getInstanceId())
            .isNotBlank();

        Wa.WebMessageInfo info = Wa.WebMessageInfo.newBuilder()
            .setKey(Wa.MessageKey.newBuilder()
                .setRemoteJid("628222@s.whatsapp.net")
                .setId("PAY1")
                .setFromMe(false)
                .build())
            .setMessage(PaymentMessages.requestPayment(
                "IDR", 25_000_000L, "628111@s.whatsapp.net", null, 0L))
            .setPaymentInfo(Wa.PaymentInfo.newBuilder()
                .setStatus(Wa.PaymentInfo.Status.COMPLETE)
                .setTxnStatus(Wa.PaymentInfo.TxnStatus.COMPLETED)
                .setPrimaryAmount(Wa.Money.newBuilder()
                    .setValue(2_500_000L)
                    .setOffset(100)
                    .setCurrencyCode("IDR")
                    .build())
                .setReceiverJid("628111@s.whatsapp.net")
                .build())
            .build();
        var decoded = MessageReceiver.fromWebMessageInfo(info, null).orElseThrow();
        assertThat(decoded.paymentInfo()).isNotNull();
        assertThat(decoded.paymentStatus().complete()).isTrue();
        assertThat(decoded.paymentStatus().amount1000()).isEqualTo(25_000_000L);
        assertThat(decoded.paymentStatus().currency()).isEqualTo("IDR");
    }
}
