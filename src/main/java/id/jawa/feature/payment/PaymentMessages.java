package id.jawa.feature.payment;

import com.google.protobuf.ByteString;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.proto.Wa;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Builders for WhatsApp payment and commerce checkout messages.
 * <p>
 * Two families live here. The in-chat payment protocol messages
 * ({@code requestPaymentMessage}, {@code sendPaymentMessage},
 * decline/cancel, payment invite, invoice, order) are plain protobuf
 * fields of {@link Wa.Message}, the same shapes whatsmeow/Baileys expose.
 * Amounts on that wire are thousandths of the currency unit
 * ({@code amount1000}).
 * <p>
 * The Business checkout flows are interactive native-flow messages:
 * a {@code review_and_pay} button carries the {@code order_details}
 * parameters (reference id, itemised order, total) and a
 * {@code payment_info} button carries the same order payload for the
 * payment-info flow. Amounts there are integer {@code value} with an
 * {@code offset} divisor (100 for two-decimal currencies), and the
 * arithmetic must be exact: item amount x quantity sums to the
 * subtotal, and subtotal + tax + shipping - discount equals the total.
 * Rendering and actual money movement depend on the recipient market
 * and the business payment configuration; JaWa only builds the wire
 * messages, it never moves money itself.
 */
public final class PaymentMessages {

    private PaymentMessages() {}

    /** Native-flow button name for the review-and-pay checkout. */
    public static final String REVIEW_AND_PAY = "review_and_pay";
    /** Native-flow button name for the payment-info flow. */
    public static final String PAYMENT_INFO = "payment_info";
    /** Native-flow button name for order-status updates. */
    public static final String ORDER_STATUS = "order_status";

    // ------------------------------------------------------------------
    // In-chat payment protocol messages
    // ------------------------------------------------------------------

    /**
     * Builds a payment request. {@code amount1000} is the amount in
     * thousandths of the currency unit (for example 50_000_000 for
     * 50,000.00). {@code requestFrom} is the requester JID the payer
     * pays; {@code note} and {@code expiryTimestampSec} are optional
     * (null/0 leaves them unset).
     */
    public static Wa.Message requestPayment(String currencyCodeIso4217,
                                            long amount1000,
                                            String requestFrom,
                                            String note,
                                            long expiryTimestampSec) {
        return requestPayment(currencyCodeIso4217, amount1000, requestFrom,
            note, expiryTimestampSec, null);
    }

    /** Payment request with an explicit payment background. */
    public static Wa.Message requestPayment(String currencyCodeIso4217,
                                            long amount1000,
                                            String requestFrom,
                                            String note,
                                            long expiryTimestampSec,
                                            Wa.PaymentBackground background) {
        String currency = requireCurrency(currencyCodeIso4217);
        if (amount1000 <= 0) {
            throw new IllegalArgumentException("amount1000 must be positive");
        }
        if (requestFrom == null || requestFrom.isBlank()) {
            throw new IllegalArgumentException("requestFrom JID is required");
        }
        Wa.Message.RequestPaymentMessage.Builder b =
            Wa.Message.RequestPaymentMessage.newBuilder()
                .setCurrencyCodeIso4217(currency)
                .setAmount1000(amount1000)
                .setRequestFrom(requestFrom)
                .setAmount(Wa.Money.newBuilder()
                    .setValue(amount1000)
                    .setOffset(1000)
                    .setCurrencyCode(currency)
                    .build());
        if (note != null && !note.isBlank()) {
            b.setNoteMessage(MessageEncoder.text(note));
        }
        if (expiryTimestampSec > 0) {
            b.setExpiryTimestamp(expiryTimestampSec);
        }
        if (background != null) {
            b.setBackground(background);
        }
        return Wa.Message.newBuilder().setRequestPaymentMessage(b.build()).build();
    }

    /**
     * Builds a send-payment message, optionally answering an earlier
     * payment request ({@code requestMessageKey}). The actual transfer
     * is performed by the WhatsApp payment rail, not by this message;
     * {@code transactionData} is the opaque rail payload when present.
     */
    public static Wa.Message sendPayment(String note,
                                         Wa.MessageKey requestMessageKey,
                                         String transactionData,
                                         Wa.PaymentBackground background) {
        Wa.Message.SendPaymentMessage.Builder b =
            Wa.Message.SendPaymentMessage.newBuilder();
        if (note != null && !note.isBlank()) {
            b.setNoteMessage(MessageEncoder.text(note));
        }
        if (requestMessageKey != null) {
            b.setRequestMessageKey(requestMessageKey);
        }
        if (transactionData != null && !transactionData.isBlank()) {
            b.setTransactionData(transactionData);
        }
        if (background != null) {
            b.setBackground(background);
        }
        return Wa.Message.newBuilder().setSendPaymentMessage(b.build()).build();
    }

    /** Declines a received payment request. */
    public static Wa.Message declinePaymentRequest(Wa.MessageKey requestKey) {
        if (requestKey == null) {
            throw new IllegalArgumentException("request key is required");
        }
        return Wa.Message.newBuilder()
            .setDeclinePaymentRequestMessage(
                Wa.Message.DeclinePaymentRequestMessage.newBuilder()
                    .setKey(requestKey).build())
            .build();
    }

    /** Cancels a payment request this account sent earlier. */
    public static Wa.Message cancelPaymentRequest(Wa.MessageKey requestKey) {
        if (requestKey == null) {
            throw new IllegalArgumentException("request key is required");
        }
        return Wa.Message.newBuilder()
            .setCancelPaymentRequestMessage(
                Wa.Message.CancelPaymentRequestMessage.newBuilder()
                    .setKey(requestKey).build())
            .build();
    }

    /** Payment-service invite (FBPAY/NOVI/UPI), optional expiry in seconds. */
    public static Wa.Message paymentInvite(
            Wa.Message.PaymentInviteMessage.ServiceType serviceType,
            long expiryTimestampSec) {
        if (serviceType == null
                || serviceType == Wa.Message.PaymentInviteMessage.ServiceType.UNKNOWN) {
            throw new IllegalArgumentException("a concrete payment service type is required");
        }
        Wa.Message.PaymentInviteMessage.Builder b =
            Wa.Message.PaymentInviteMessage.newBuilder().setServiceType(serviceType);
        if (expiryTimestampSec > 0) {
            b.setExpiryTimestamp(expiryTimestampSec);
        }
        return Wa.Message.newBuilder().setPaymentInviteMessage(b.build()).build();
    }

    /**
     * Default payment background. WhatsApp renders the placeholder and
     * text colours when no media background is attached.
     */
    public static Wa.PaymentBackground defaultBackground(int placeholderArgb,
                                                          int textArgb,
                                                          int subtextArgb) {
        return Wa.PaymentBackground.newBuilder()
            .setId("DEFAULT")
            .setPlaceholderArgb(placeholderArgb)
            .setTextArgb(textArgb)
            .setSubtextArgb(subtextArgb)
            .setType(Wa.PaymentBackground.Type.DEFAULT)
            .build();
    }

    /** Invoice message: a note plus the opaque invoice token. */
    public static Wa.Message invoice(String note, String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("invoice token is required");
        }
        Wa.Message.InvoiceMessage.Builder b =
            Wa.Message.InvoiceMessage.newBuilder().setToken(token);
        if (note != null && !note.isBlank()) {
            b.setNote(note);
        }
        return Wa.Message.newBuilder().setInvoiceMessage(b.build()).build();
    }

    /**
     * Catalog order summary message (the checkout card a buyer sends
     * from a catalog, or a business echoes back). Totals are in
     * thousandths of the currency unit.
     */
    public static Wa.Message order(String orderId, int itemCount,
                                   Wa.Message.OrderMessage.OrderStatus status,
                                   String message, String orderTitle,
                                   String sellerJid, String token,
                                   long totalAmount1000, String totalCurrencyCode,
                                   byte[] thumbnail) {
        if (orderId == null || orderId.isBlank()) {
            throw new IllegalArgumentException("orderId is required");
        }
        Wa.Message.OrderMessage.Builder b = Wa.Message.OrderMessage.newBuilder()
            .setOrderId(orderId)
            .setItemCount(Math.max(0, itemCount))
            .setSurface(Wa.Message.OrderMessage.OrderSurface.CATALOG)
            .setMessageVersion(1);
        if (status != null) b.setStatus(status);
        if (message != null && !message.isBlank()) b.setMessage(message);
        if (orderTitle != null && !orderTitle.isBlank()) b.setOrderTitle(orderTitle);
        if (sellerJid != null && !sellerJid.isBlank()) b.setSellerJid(sellerJid);
        if (token != null && !token.isBlank()) b.setToken(token);
        if (totalAmount1000 > 0) {
            b.setTotalAmount1000(totalAmount1000);
            b.setTotalCurrencyCode(requireCurrency(totalCurrencyCode));
        }
        if (thumbnail != null && thumbnail.length > 0) {
            b.setThumbnail(ByteString.copyFrom(thumbnail));
        }
        return Wa.Message.newBuilder().setOrderMessage(b.build()).build();
    }

    // ------------------------------------------------------------------
    // Business checkout native flows
    // ------------------------------------------------------------------

    /** Integer amount with divisor offset, e.g. value 21000 offset 100 = 210.00. */
    public record Amount(long value, int offset) {
        public Amount {
            if (value < 0) throw new IllegalArgumentException("amount value must not be negative");
            if (offset <= 0) throw new IllegalArgumentException("amount offset must be positive");
        }

        /** Amount from whole currency units with a two-decimal offset. */
        public static Amount ofUnits(long units) {
            return new Amount(Math.multiplyExact(units, 100L), 100);
        }

        String json() {
            return "{\"value\":" + value + ",\"offset\":" + offset + "}";
        }
    }

    /** One checkout line item. */
    public record Item(String retailerId, String name, Amount amount, int quantity) {
        public Item {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("item name is required");
            }
            if (amount == null) {
                throw new IllegalArgumentException("item amount is required");
            }
            if (quantity <= 0) {
                throw new IllegalArgumentException("item quantity must be positive");
            }
        }
    }

    /**
     * Itemised checkout order for {@code review_and_pay} /
     * {@code payment_info}. Build via {@link #builder()}; arithmetic is
     * validated in {@link Builder#build()} when items are present.
     * {@code paymentSettingsJson} is the raw JSON array naming the
     * payment route (gateway configuration, UPI intent link, Pix key,
     * payment link) exactly as the business payment setup provides it;
     * null leaves the route to the recipient client defaults.
     */
    public record Checkout(String referenceId, String type, String paymentType,
                           String paymentSettingsJson, String currency,
                           Amount totalAmount, String orderStatus,
                           String description, Amount subtotal, Amount tax,
                           Amount shipping, Amount discount, List<Item> items) {

        public static Builder builder() { return new Builder(); }

        public static final class Builder {
            private String referenceId;
            private String type = "digital-goods";
            private String paymentType;
            private String paymentSettingsJson;
            private String currency;
            private Amount totalAmount;
            private String orderStatus = "pending";
            private String description;
            private Amount subtotal;
            private Amount tax;
            private Amount shipping;
            private Amount discount;
            private List<Item> items = List.of();

            public Builder referenceId(String v) { referenceId = v; return this; }
            public Builder type(String v) { type = v; return this; }
            public Builder paymentType(String v) { paymentType = v; return this; }
            public Builder paymentSettingsJson(String v) { paymentSettingsJson = v; return this; }
            public Builder currency(String v) { currency = v; return this; }
            public Builder totalAmount(Amount v) { totalAmount = v; return this; }
            public Builder orderStatus(String v) { orderStatus = v; return this; }
            public Builder description(String v) { description = v; return this; }
            public Builder subtotal(Amount v) { subtotal = v; return this; }
            public Builder tax(Amount v) { tax = v; return this; }
            public Builder shipping(Amount v) { shipping = v; return this; }
            public Builder discount(Amount v) { discount = v; return this; }
            public Builder items(List<Item> v) { items = v == null ? List.of() : List.copyOf(v); return this; }

            public Checkout build() {
                if (referenceId == null || referenceId.isBlank()
                        || referenceId.length() > 35
                        || !referenceId.matches("[A-Za-z0-9_.-]+")) {
                    throw new IllegalArgumentException(
                        "referenceId must be 1-35 chars of letters, digits, '_', '-', '.'");
                }
                if (!"digital-goods".equals(type) && !"physical-goods".equals(type)) {
                    throw new IllegalArgumentException(
                        "checkout type must be digital-goods or physical-goods");
                }
                String cur = requireCurrency(currency);
                if (totalAmount == null) {
                    throw new IllegalArgumentException("totalAmount is required");
                }
                int offset = totalAmount.offset();
                for (Amount a : new Amount[]{subtotal, tax, shipping, discount}) {
                    if (a != null && a.offset() != offset) {
                        throw new IllegalArgumentException(
                            "all checkout amounts must share the total offset");
                    }
                }
                Amount sub = subtotal;
                if (!items.isEmpty()) {
                    long sum = 0;
                    for (Item item : items) {
                        if (item.amount().offset() != offset) {
                            throw new IllegalArgumentException(
                                "all checkout amounts must share the total offset");
                        }
                        sum = Math.addExact(sum,
                            Math.multiplyExact(item.amount().value(), item.quantity()));
                    }
                    if (sub == null) {
                        sub = new Amount(sum, offset);
                    } else if (sub.value() != sum) {
                        throw new IllegalArgumentException(
                            "subtotal must equal the sum of item amount x quantity");
                    }
                }
                if (sub != null) {
                    long expected = sub.value()
                        + (tax == null ? 0 : tax.value())
                        + (shipping == null ? 0 : shipping.value())
                        - (discount == null ? 0 : discount.value());
                    if (expected != totalAmount.value()) {
                        throw new IllegalArgumentException(
                            "total must equal subtotal + tax + shipping - discount");
                    }
                }
                return new Checkout(referenceId, type, paymentType,
                    paymentSettingsJson, cur, totalAmount, orderStatus,
                    description, sub, tax, shipping, discount, items);
            }
        }

        /** The native-flow button parameters JSON for this checkout. */
        public String paramsJson() {
            StringBuilder b = new StringBuilder("{");
            b.append("\"reference_id\":\"").append(escape(referenceId)).append('"');
            b.append(",\"type\":\"").append(escape(type)).append('"');
            if (paymentType != null && !paymentType.isBlank()) {
                b.append(",\"payment_type\":\"").append(escape(paymentType)).append('"');
            }
            if (paymentSettingsJson != null && !paymentSettingsJson.isBlank()) {
                b.append(",\"payment_settings\":").append(paymentSettingsJson);
            }
            b.append(",\"currency\":\"").append(escape(currency)).append('"');
            b.append(",\"total_amount\":").append(totalAmount.json());
            b.append(",\"order\":{");
            b.append("\"status\":\"")
                .append(escape(orderStatus == null ? "pending" : orderStatus))
                .append('"');
            if (description != null && !description.isBlank()) {
                b.append(",\"description\":\"").append(escape(description)).append('"');
            }
            if (subtotal != null) b.append(",\"subtotal\":").append(subtotal.json());
            if (tax != null) {
                b.append(",\"tax\":").append(tax.json());
            }
            if (shipping != null) {
                b.append(",\"shipping\":").append(shipping.json());
            }
            if (discount != null) {
                b.append(",\"discount\":").append(discount.json());
            }
            if (!items.isEmpty()) {
                b.append(",\"items\":[");
                for (int i = 0; i < items.size(); i++) {
                    Item item = items.get(i);
                    if (i > 0) b.append(',');
                    b.append('{');
                    if (item.retailerId() != null && !item.retailerId().isBlank()) {
                        b.append("\"retailer_id\":\"")
                            .append(escape(item.retailerId())).append("\",");
                    }
                    b.append("\"name\":\"").append(escape(item.name())).append('"');
                    b.append(",\"amount\":").append(item.amount().json());
                    b.append(",\"quantity\":").append(item.quantity());
                    b.append('}');
                }
                b.append(']');
            }
            b.append("}}");
            return b.toString();
        }
    }

    /**
     * Review-and-pay checkout message: interactive native flow with a
     * single {@code review_and_pay} button carrying the order.
     */
    public static Wa.Message reviewAndPay(String body, String footer, Checkout checkout) {
        return nativeFlow(body, footer, REVIEW_AND_PAY, checkout);
    }

    /** Payment-info message carrying the same order payload. */
    public static Wa.Message paymentInfo(String body, String footer, Checkout checkout) {
        return nativeFlow(body, footer, PAYMENT_INFO, checkout);
    }

    /**
     * Order-status follow-up for an earlier checkout, reusing its
     * reference id. Status is one of {@code processing},
     * {@code partially-shipped}, {@code shipped}, {@code completed},
     * {@code canceled} (client-defined strings pass through).
     */
    public static Wa.Message orderStatus(String body, String footer,
                                         String referenceId, String status,
                                         String description) {
        if (referenceId == null || referenceId.isBlank()) {
            throw new IllegalArgumentException("referenceId is required");
        }
        if (status == null || status.isBlank()) {
            throw new IllegalArgumentException("order status is required");
        }
        StringBuilder params = new StringBuilder("{");
        params.append("\"reference_id\":\"").append(escape(referenceId)).append('"');
        params.append(",\"order\":{\"status\":\"").append(escape(status)).append('"');
        if (description != null && !description.isBlank()) {
            params.append(",\"description\":\"").append(escape(description)).append('"');
        }
        params.append("}}");
        return nativeFlowButton(body, footer, ORDER_STATUS, params.toString());
    }

    private static Wa.Message nativeFlow(String body, String footer,
                                         String buttonName, Checkout checkout) {
        if (checkout == null) {
            throw new IllegalArgumentException("checkout is required");
        }
        return nativeFlowButton(body, footer, buttonName, checkout.paramsJson());
    }

    private static Wa.Message nativeFlowButton(String body, String footer,
                                               String buttonName, String paramsJson) {
        return MessageEncoder.interactiveCtaButtons(body, footer,
            List.of(new MessageEncoder.CtaButton(buttonName, paramsJson)));
    }


    public record SplitParticipant(String jid, long amount1000, boolean paid) {
        public SplitParticipant {
            if (jid == null || jid.isBlank()) {
                throw new IllegalArgumentException("participant JID is required");
            }
            if (amount1000 < 0) {
                throw new IllegalArgumentException("participant amount must not be negative");
            }
        }
    }

    public record PaymentInfoStatus(Wa.PaymentInfo.Status status,
                                    Wa.PaymentInfo.TxnStatus txnStatus,
                                    long amount1000, String currency,
                                    String receiverJid,
                                    long transactionTimestamp,
                                    long expiryTimestamp,
                                    Wa.MessageKey requestMessageKey,
                                    boolean futureproofed) {
        public boolean complete() {
            return status == Wa.PaymentInfo.Status.COMPLETE
                || txnStatus == Wa.PaymentInfo.TxnStatus.COMPLETED
                || txnStatus == Wa.PaymentInfo.TxnStatus.SUCCESS;
        }
    }

    public static Wa.Message splitPayment(String splitId, long totalAmount1000,
                                          String currencyCode, String description,
                                          String requesterJid,
                                          List<SplitParticipant> participants,
                                          long createdAtMs) {
        String id = requireText(splitId, "splitId");
        String currency = requireCurrency(currencyCode);
        if (totalAmount1000 <= 0) {
            throw new IllegalArgumentException("totalAmount1000 must be positive");
        }
        if (participants == null || participants.isEmpty()) {
            throw new IllegalArgumentException("at least one split participant is required");
        }
        long assigned = 0L;
        Wa.Message.SplitPaymentMessage.Builder b =
            Wa.Message.SplitPaymentMessage.newBuilder()
                .setSplitId(id)
                .setTotalAmount(money1000(totalAmount1000, currency));
        if (description != null && !description.isBlank()) {
            b.setDescription(description);
        }
        if (requesterJid != null && !requesterJid.isBlank()) {
            b.setRequesterJid(requesterJid);
        }
        for (SplitParticipant participant : participants) {
            if (participant == null) {
                throw new IllegalArgumentException("split participant must not be null");
            }
            assigned = Math.addExact(assigned, participant.amount1000());
            b.addParticipants(Wa.Message.SplitPaymentParticipant.newBuilder()
                .setJid(participant.jid())
                .setAmount(money1000(participant.amount1000(), currency))
                .setStatus(participant.paid()
                    ? Wa.Message.SplitPaymentParticipant.SplitPaymentStatus.PAID
                    : Wa.Message.SplitPaymentParticipant.SplitPaymentStatus.PENDING)
                .build());
        }
        if (assigned != totalAmount1000) {
            throw new IllegalArgumentException(
                "split participant amounts must add up to the total");
        }
        b.setCreatedAtMs(createdAtMs > 0 ? createdAtMs : System.currentTimeMillis());
        return Wa.Message.newBuilder().setSplitPaymentMessage(b.build()).build();
    }

    public static Wa.Message splitPaymentEvenly(String splitId, long totalAmount1000,
                                                String currencyCode, String description,
                                                String requesterJid,
                                                List<String> participantJids) {
        if (participantJids == null || participantJids.isEmpty()) {
            throw new IllegalArgumentException("at least one split participant is required");
        }
        if (totalAmount1000 <= 0) {
            throw new IllegalArgumentException("totalAmount1000 must be positive");
        }
        long base = totalAmount1000 / participantJids.size();
        long remainder = totalAmount1000 % participantJids.size();
        List<SplitParticipant> participants = new ArrayList<>();
        for (int i = 0; i < participantJids.size(); i++) {
            participants.add(new SplitParticipant(participantJids.get(i),
                base + (i < remainder ? 1L : 0L), false));
        }
        return splitPayment(splitId, totalAmount1000, currencyCode, description,
            requesterJid, participants, 0L);
    }

    public static Wa.Message splitPaymentUpdate(String splitId, String participantJid) {
        return Wa.Message.newBuilder()
            .setSplitPaymentUpdateMessage(
                Wa.Message.SplitPaymentUpdateMessage.newBuilder()
                    .setSplitId(requireText(splitId, "splitId"))
                    .setParticipantJid(requireText(participantJid, "participantJid"))
                    .build())
            .build();
    }

    public static Wa.Message paymentReminder(
            String reminderId, String instanceId, String description,
            Wa.Message.PaymentReminderMessage.ReminderFrequency frequency,
            Wa.Message.PaymentReminderMessage.ReminderStatus status,
            String payeeVpa, String payeeJid, String payerJid,
            long amount1000, String currencyCode) {
        if (amount1000 < 0) {
            throw new IllegalArgumentException("amount1000 must not be negative");
        }
        Wa.Message.PaymentReminderMessage.Builder b =
            Wa.Message.PaymentReminderMessage.newBuilder()
                .setReminderId(requireText(reminderId, "reminderId"));
        b.setInstanceId(instanceId != null && !instanceId.isBlank()
            ? instanceId : UUID.randomUUID().toString());
        if (description != null && !description.isBlank()) b.setDescription(description);
        if (frequency != null) b.setFrequency(frequency);
        if (status != null) b.setStatus(status);
        if (payeeVpa != null && !payeeVpa.isBlank()) b.setPayeeVpa(payeeVpa);
        if (payeeJid != null && !payeeJid.isBlank()) b.setPayeeJid(payeeJid);
        if (payerJid != null && !payerJid.isBlank()) b.setPayerJid(payerJid);
        if (amount1000 > 0) {
            b.setAmount(money1000(amount1000, requireCurrency(currencyCode)));
        }
        return Wa.Message.newBuilder().setPaymentReminderMessage(b.build()).build();
    }

    public static PaymentInfoStatus paymentInfoStatus(Wa.PaymentInfo info) {
        if (info == null) return null;
        long amount = info.hasAmount1000() ? info.getAmount1000() : 0L;
        String currency = info.hasCurrency() && !info.getCurrency().isBlank()
            ? info.getCurrency() : null;
        if (info.hasPrimaryAmount()) {
            Wa.Money primary = info.getPrimaryAmount();
            if (amount == 0L && primary.hasValue()) {
                int offset = primary.hasOffset() && primary.getOffset() > 0
                    ? primary.getOffset() : 1000;
                amount = Math.round(primary.getValue() * (1000.0 / offset));
            }
            if (currency == null && primary.hasCurrencyCode()
                    && !primary.getCurrencyCode().isBlank()) {
                currency = primary.getCurrencyCode();
            }
        }
        return new PaymentInfoStatus(
            info.hasStatus() ? info.getStatus() : Wa.PaymentInfo.Status.UNKNOWN_STATUS,
            info.hasTxnStatus() ? info.getTxnStatus() : Wa.PaymentInfo.TxnStatus.UNKNOWN,
            amount, currency,
            info.hasReceiverJid() ? info.getReceiverJid() : null,
            info.hasTransactionTimestamp() ? info.getTransactionTimestamp() : 0L,
            info.hasExpiryTimestamp() ? info.getExpiryTimestamp() : 0L,
            info.hasRequestMessageKey() ? info.getRequestMessageKey() : null,
            info.getFutureproofed());
    }

    private static Wa.Money money1000(long amount1000, String currency) {
        return Wa.Money.newBuilder()
            .setValue(amount1000)
            .setOffset(1000)
            .setCurrencyCode(currency)
            .build();
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value;
    }

    // ------------------------------------------------------------------
    // Incoming text extraction
    // ------------------------------------------------------------------

    /**
     * Plain-text summary of an incoming payment/order/invoice message,
     * or null when the message is not one of those.
     */
    public static String plainText(Wa.Message message) {
        if (message == null) return null;
        if (message.hasRequestPaymentMessage()) {
            var r = message.getRequestPaymentMessage();
            StringBuilder b = new StringBuilder("[Payment request");
            if (r.hasAmount1000() && r.hasCurrencyCodeIso4217()) {
                b.append(' ').append(format1000(r.getAmount1000()))
                    .append(' ').append(r.getCurrencyCodeIso4217());
            }
            b.append(']');
            appendNote(b, r.hasNoteMessage() ? r.getNoteMessage() : null);
            return b.toString();
        }
        if (message.hasSendPaymentMessage()) {
            var s = message.getSendPaymentMessage();
            StringBuilder b = new StringBuilder("[Payment sent]");
            appendNote(b, s.hasNoteMessage() ? s.getNoteMessage() : null);
            return b.toString();
        }
        if (message.hasDeclinePaymentRequestMessage()) {
            return "[Payment request declined]";
        }
        if (message.hasCancelPaymentRequestMessage()) {
            return "[Payment request cancelled]";
        }
        if (message.hasPaymentInviteMessage()) {
            return "[Payment invite: "
                + message.getPaymentInviteMessage().getServiceType() + "]";
        }

        if (message.hasSplitPaymentMessage()) {
            var split = message.getSplitPaymentMessage();
            StringBuilder b = new StringBuilder("[Split payment");
            if (split.hasTotalAmount()) {
                b.append(' ').append(formatMoney(split.getTotalAmount()));
            }
            b.append(']');
            if (split.hasDescription() && !split.getDescription().isBlank()) {
                b.append(' ').append(split.getDescription());
            }
            return b.toString();
        }
        if (message.hasSplitPaymentUpdateMessage()) {
            var update = message.getSplitPaymentUpdateMessage();
            return "[Split payment update " + update.getSplitId() + " "
                + update.getParticipantJid() + "]";
        }
        if (message.hasPaymentReminderMessage()) {
            var reminder = message.getPaymentReminderMessage();
            StringBuilder b = new StringBuilder("[Payment reminder");
            if (reminder.hasAmount()) {
                b.append(' ').append(formatMoney(reminder.getAmount()));
            }
            b.append(']');
            if (reminder.hasDescription() && !reminder.getDescription().isBlank()) {
                b.append(' ').append(reminder.getDescription());
            }
            return b.toString();
        }
        if (message.hasInvoiceMessage()) {
            var inv = message.getInvoiceMessage();
            return inv.hasNote() && !inv.getNote().isBlank()
                ? "[Invoice] " + inv.getNote() : "[Invoice]";
        }
        if (message.hasOrderMessage()) {
            var o = message.getOrderMessage();
            StringBuilder b = new StringBuilder("[Order");
            if (o.hasOrderTitle() && !o.getOrderTitle().isBlank()) {
                b.append(' ').append(o.getOrderTitle());
            }
            if (o.hasTotalAmount1000() && o.hasTotalCurrencyCode()) {
                b.append(' ').append(format1000(o.getTotalAmount1000()))
                    .append(' ').append(o.getTotalCurrencyCode());
            }
            b.append(']');
            if (o.hasMessage() && !o.getMessage().isBlank()) {
                b.append(' ').append(o.getMessage());
            }
            return b.toString();
        }
        return null;
    }

    private static void appendNote(StringBuilder b, Wa.Message note) {
        if (note != null && note.hasConversation()
                && !note.getConversation().isBlank()) {
            b.append(' ').append(note.getConversation());
        }
    }

    private static String formatMoney(Wa.Money money) {
        int offset = money.hasOffset() && money.getOffset() > 0
            ? money.getOffset() : 1000;
        long amount1000 = Math.round(money.getValue() * (1000.0 / offset));
        String currency = money.hasCurrencyCode() ? money.getCurrencyCode() : "";
        return format1000(amount1000) + (currency.isBlank() ? "" : " " + currency);
    }

    private static String format1000(long amount1000) {
        long whole = amount1000 / 1000;
        long frac = Math.abs(amount1000 % 1000);
        return frac == 0 ? Long.toString(whole)
            : whole + "." + String.format(Locale.ROOT, "%03d", frac)
                .replaceAll("0+$", "");
    }

    private static String requireCurrency(String currency) {
        if (currency == null || !currency.matches("[A-Za-z]{3}")) {
            throw new IllegalArgumentException(
                "currency must be a 3-letter ISO 4217 code");
        }
        return currency.toUpperCase(Locale.ROOT);
    }

    private static String escape(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) {
                        b.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        return b.toString();
    }
}
