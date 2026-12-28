package id.jawa.feature.messaging;

import com.google.protobuf.ByteString;
import com.google.protobuf.Descriptors;
import id.jawa.feature.bot.RichMessage;
import id.jawa.proto.Wa;
import id.jawa.protocol.crypto.Bytes;

import java.util.List;

/**
 * Builder and encoder utility for constructing WhatsApp Protocol Buffer {@link Wa.Message} payloads.
 * <p>
 * Supports text, interactive buttons, list dropdowns, carousels, media (image, audio, video, document,
 * sticker), location, contact cards, quoted replies, reactions, and PKCS#7/randomized padding.
 */
public final class MessageEncoder {

    private MessageEncoder() {}

    public static byte[] encode(Wa.Message msg) {
        byte[] body = msg.toByteArray();
        return pad(body);
    }

    public static byte[] unpad(byte[] padded) {
        if (padded == null || padded.length == 0) {
            throw new IllegalArgumentException("empty payload");
        }
        int n = padded[padded.length - 1] & 0xFF;
        if (n == 0 || n > padded.length || n > 16) {
            throw new IllegalArgumentException("invalid pad length: " + n);
        }
        return Bytes.slice(padded, 0, padded.length - n);
    }

    public static byte[] pad(byte[] body) {
        int n = (Bytes.random(1)[0] & 0x0F) + 1;
        byte[] out = new byte[body.length + n];
        System.arraycopy(body, 0, out, 0, body.length);
        byte pad = (byte) n;
        for (int i = body.length; i < out.length; i++) out[i] = pad;
        return out;
    }

    public static Wa.Message forwarded(Wa.Message message) {
        if (message == null) {
            throw new IllegalArgumentException("message is required");
        }
        Wa.Message inner = message;
        if (inner.hasEphemeralMessage()
                && inner.getEphemeralMessage().hasMessage()) {
            inner = inner.getEphemeralMessage().getMessage();
        }
        if (inner.hasDeviceSentMessage()
                && inner.getDeviceSentMessage().hasMessage()) {
            inner = inner.getDeviceSentMessage().getMessage();
        }
        if (!inner.getConversation().isBlank()) {
            Wa.ContextInfo ctx = Wa.ContextInfo.newBuilder()
                .setIsForwarded(true).setForwardingScore(1).build();
            return Wa.Message.newBuilder().setExtendedTextMessage(
                Wa.Message.ExtendedTextMessage.newBuilder()
                    .setText(inner.getConversation()).setContextInfo(ctx))
                .build();
        }
        Wa.Message.Builder out = inner.toBuilder();
        boolean marked = false;
        for (Descriptors.FieldDescriptor field
                : inner.getDescriptorForType().getFields()) {
            if (!inner.hasField(field)
                    || field.getType() != Descriptors.FieldDescriptor.Type.MESSAGE
                    || "messageContextInfo".equals(field.getName())) {
                continue;
            }
            com.google.protobuf.Message sub =
                (com.google.protobuf.Message) inner.getField(field);
            Descriptors.FieldDescriptor ctxField =
                sub.getDescriptorForType().findFieldByName("contextInfo");
            if (ctxField == null) continue;
            Wa.ContextInfo.Builder ctx = sub.hasField(ctxField)
                ? ((Wa.ContextInfo) sub.getField(ctxField)).toBuilder()
                : Wa.ContextInfo.newBuilder();
            int score = ctx.hasForwardingScore() ? ctx.getForwardingScore() : 0;
            ctx.setIsForwarded(true).setForwardingScore(score + 1);
            ctx.clearStanzaId().clearParticipant().clearQuotedMessage()
                .clearRemoteJid();
            com.google.protobuf.Message.Builder subBuilder = sub.toBuilder();
            subBuilder.setField(ctxField, ctx.build());
            out.setField(field, subBuilder.build());
            marked = true;
        }
        if (!marked) {
            throw new IllegalArgumentException(
                "message type cannot be forwarded with a forwarded label");
        }
        return out.build();
    }

    public static Wa.Message pinInChatMessage(String chatJid, String targetMsgId,
                                              String targetParticipant,
                                              boolean fromMe, boolean pin,
                                              long timestampMs) {
        return Wa.Message.newBuilder().setPinInChatMessage(
            Wa.Message.PinInChatMessage.newBuilder()
                .setKey(messageKey(chatJid, targetParticipant, targetMsgId, fromMe))
                .setType(pin
                    ? Wa.Message.PinInChatMessage.Type.PIN_FOR_ALL
                    : Wa.Message.PinInChatMessage.Type.UNPIN_FOR_ALL)
                .setSenderTimestampMs(timestampMs)).build();
    }

    public static Wa.Message keepInChatMessage(String chatJid, String targetMsgId,
                                               String targetParticipant,
                                               boolean fromMe, boolean keep,
                                               long timestampMs) {
        return Wa.Message.newBuilder().setKeepInChatMessage(
            Wa.Message.KeepInChatMessage.newBuilder()
                .setKey(messageKey(chatJid, targetParticipant, targetMsgId, fromMe))
                .setKeepType(keep ? Wa.KeepType.KEEP_FOR_ALL
                    : Wa.KeepType.UNDO_KEEP_FOR_ALL)
                .setTimestampMs(timestampMs)).build();
    }

    public static Wa.Message text(String text) {
        return Wa.Message.newBuilder().setConversation(text).build();
    }

    public static Wa.Message statusTextMessage(String text, int backgroundArgb, int fontType) {
        var ext = Wa.Message.ExtendedTextMessage.newBuilder()
            .setText(text)
            .setBackgroundArgb(backgroundArgb);
        var font = Wa.Message.ExtendedTextMessage.FontType.forNumber(fontType);
        if (font != null) {
            ext.setFont(font);
        }
        return Wa.Message.newBuilder().setExtendedTextMessage(ext).build();
    }

    public static Wa.Message locationMessage(double latitude, double longitude,
                                             String name, String address) {
        Wa.Message.LocationMessage.Builder b = Wa.Message.LocationMessage.newBuilder()
            .setDegreesLatitude(latitude)
            .setDegreesLongitude(longitude);
        if (name != null && !name.isEmpty())       b.setName(name);
        if (address != null && !address.isEmpty()) b.setAddress(address);
        return Wa.Message.newBuilder().setLocationMessage(b.build()).build();
    }

    public record LiveLocation(double latitude, double longitude,
                               int accuracyInMeters, float speedInMps,
                               int headingDegrees, String caption,
                               long sequenceNumber, int timeOffsetSeconds,
                               byte[] jpegThumbnail) {
        public LiveLocation(double latitude, double longitude, String caption,
                            long sequenceNumber) {
            this(latitude, longitude, 0, 0f, 0, caption, sequenceNumber, 0, null);
        }
    }

    public static Wa.Message liveLocationMessage(LiveLocation location) {
        if (location == null
                || location.latitude() < -90 || location.latitude() > 90
                || location.longitude() < -180 || location.longitude() > 180) {
            throw new IllegalArgumentException("valid coordinates are required");
        }
        Wa.Message.LiveLocationMessage.Builder builder =
            Wa.Message.LiveLocationMessage.newBuilder()
                .setDegreesLatitude(location.latitude())
                .setDegreesLongitude(location.longitude())
                .setSequenceNumber(location.sequenceNumber());
        if (location.accuracyInMeters() > 0) {
            builder.setAccuracyInMeters(location.accuracyInMeters());
        }
        if (location.speedInMps() > 0) builder.setSpeedInMps(location.speedInMps());
        if (location.headingDegrees() > 0) {
            builder.setDegreesClockwiseFromMagneticNorth(
                location.headingDegrees() % 360);
        }
        if (location.caption() != null && !location.caption().isBlank()) {
            builder.setCaption(location.caption());
        }
        if (location.timeOffsetSeconds() > 0) {
            builder.setTimeOffset(location.timeOffsetSeconds());
        }
        if (location.jpegThumbnail() != null
                && location.jpegThumbnail().length > 0) {
            builder.setJpegThumbnail(ByteString.copyFrom(location.jpegThumbnail()));
        }
        return Wa.Message.newBuilder().setLiveLocationMessage(builder.build()).build();
    }

    public static Wa.Message contactMessage(String displayName, String vcard) {
        Wa.Message.ContactMessage contact = Wa.Message.ContactMessage.newBuilder()
            .setDisplayName(displayName == null ? "" : displayName)
            .setVcard(vcard)
            .build();
        return Wa.Message.newBuilder().setContactMessage(contact).build();
    }

    public record ContactCard(String displayName, String vcard) {
        public static ContactCard of(String displayName, String phoneNumber) {
            String digits = phoneNumber == null ? ""
                : phoneNumber.replaceAll("[^0-9]", "");
            String vcard = "BEGIN:VCARD\nVERSION:3.0\nFN:"
                + (displayName == null ? "" : displayName)
                + "\nTEL;type=CELL;waid=" + digits + ":+" + digits
                + "\nEND:VCARD";
            return new ContactCard(displayName, vcard);
        }
    }

    public static Wa.Message contactsArrayMessage(String displayName,
                                                  List<ContactCard> contacts) {
        if (contacts == null || contacts.isEmpty()) {
            throw new IllegalArgumentException("at least one contact is required");
        }
        Wa.Message.ContactsArrayMessage.Builder builder =
            Wa.Message.ContactsArrayMessage.newBuilder();
        String name = displayName;
        if (name == null || name.isBlank()) {
            name = contacts.size() == 1
                ? contacts.get(0).displayName()
                : contacts.size() + " contacts";
        }
        builder.setDisplayName(name == null ? "" : name);
        for (ContactCard contact : contacts) {
            if (contact == null || contact.vcard() == null
                    || contact.vcard().isBlank()) {
                throw new IllegalArgumentException("contact vcard is required");
            }
            builder.addContacts(Wa.Message.ContactMessage.newBuilder()
                .setDisplayName(contact.displayName() == null
                    ? "" : contact.displayName())
                .setVcard(contact.vcard()));
        }
        return Wa.Message.newBuilder()
            .setContactsArrayMessage(builder.build()).build();
    }

    public static Wa.Message viewOnceWrap(Wa.Message inner) {
        return Wa.Message.newBuilder()
            .setViewOnceMessageV2(Wa.Message.FutureProofMessage.newBuilder()
                .setMessage(inner).build())
            .build();
    }

    public static Wa.Message viewOnceExtensionWrap(Wa.Message inner) {
        return Wa.Message.newBuilder()
            .setViewOnceMessageV2Extension(Wa.Message.FutureProofMessage.newBuilder()
                .setMessage(inner).build())
            .build();
    }

    public static Wa.Message pollMessage(String name,
                                         List<String> options,
                                         int selectableCount) {
        return pollMessage(name, options, selectableCount, Bytes.random(32));
    }

    public static Wa.Message pollMessage(String name,
                                         List<String> options,
                                         int selectableCount,
                                         byte[] messageSecret) {
        if (messageSecret == null || messageSecret.length != 32) {
            throw new IllegalArgumentException("messageSecret must be 32 bytes");
        }
        Wa.Message.PollCreationMessage.Builder pcm = Wa.Message.PollCreationMessage.newBuilder()
            .setName(name)
            .setSelectableOptionsCount(selectableCount);
        for (String opt : options) {
            pcm.addOptions(Wa.Message.PollCreationMessage.Option.newBuilder()
                .setOptionName(opt).build());
        }
        Wa.MessageContextInfo mci = Wa.MessageContextInfo.newBuilder()
            .setMessageSecret(ByteString.copyFrom(messageSecret))
            .build();
        Wa.Message.Builder mb = Wa.Message.newBuilder().setMessageContextInfo(mci);
        if (selectableCount == 1) {
            mb.setPollCreationMessageV3(pcm.build());
        } else {
            mb.setPollCreationMessage(pcm.build());
        }
        return mb.build();
    }

    /**
     * Adds a random message secret to poll/event creations that lack one, so
     * encrypted votes/responses/edits can be decrypted later. Other messages
     * are returned unchanged.
     */
    public static Wa.Message ensureMessageSecret(Wa.Message message) {
        if (message == null) return null;
        Wa.Message inner = MessageSecretManager.unwrap(message);
        boolean needsSecret = MessageSecretManager.pollOf(inner) != null
            || inner.hasEventMessage();
        if (!needsSecret || MessageSecretManager.secretOf(message) != null
                || MessageSecretManager.secretOf(inner) != null) {
            return message;
        }
        Wa.MessageContextInfo.Builder mci = message.hasMessageContextInfo()
            ? message.getMessageContextInfo().toBuilder()
            : Wa.MessageContextInfo.newBuilder();
        mci.setMessageSecret(ByteString.copyFrom(Bytes.random(32)));
        return message.toBuilder().setMessageContextInfo(mci.build()).build();
    }

    public static Wa.MessageKey messageKey(String chatJid, String senderJid,
                                           String msgId, boolean fromMe) {
        Wa.MessageKey.Builder key = Wa.MessageKey.newBuilder()
            .setRemoteJid(chatJid)
            .setFromMe(fromMe)
            .setId(msgId);
        // whatsmeow BuildMessageKey parity: participant is only set for
        // other people's group messages. Own messages (fromMe) omit it;
        // clients silently drop e.g. reactions whose key carries the
        // own participant.
        if (!fromMe && chatJid != null && chatJid.endsWith("@g.us")
                && senderJid != null && !senderJid.isBlank()) {
            key.setParticipant(senderJid);
        }
        return key.build();
    }

    public static Wa.Message pollVoteMessage(
            String chatJid, String pollSenderJid, String pollMsgId,
            boolean pollFromMe, MessageSecretCrypto.Encrypted vote,
            long timestampMs) {
        Wa.Message.PollUpdateMessage update = Wa.Message.PollUpdateMessage.newBuilder()
            .setPollCreationMessageKey(
                messageKey(chatJid, pollSenderJid, pollMsgId, pollFromMe))
            .setVote(Wa.Message.PollEncValue.newBuilder()
                .setEncPayload(ByteString.copyFrom(vote.encPayload()))
                .setEncIv(ByteString.copyFrom(vote.encIv()))
                .build())
            .setSenderTimestampMs(timestampMs)
            .build();
        return Wa.Message.newBuilder().setPollUpdateMessage(update).build();
    }

    public static Wa.Message encReactionMessage(
            String chatJid, String targetSenderJid, String targetMsgId,
            boolean targetFromMe, MessageSecretCrypto.Encrypted enc) {
        Wa.Message.EncReactionMessage reaction = Wa.Message.EncReactionMessage.newBuilder()
            .setTargetMessageKey(
                messageKey(chatJid, targetSenderJid, targetMsgId, targetFromMe))
            .setEncPayload(ByteString.copyFrom(enc.encPayload()))
            .setEncIv(ByteString.copyFrom(enc.encIv()))
            .build();
        return Wa.Message.newBuilder().setEncReactionMessage(reaction).build();
    }

    public static Wa.Message encCommentMessage(
            String chatJid, String targetSenderJid, String targetMsgId,
            boolean targetFromMe, MessageSecretCrypto.Encrypted enc) {
        Wa.Message.EncCommentMessage comment = Wa.Message.EncCommentMessage.newBuilder()
            .setTargetMessageKey(
                messageKey(chatJid, targetSenderJid, targetMsgId, targetFromMe))
            .setEncPayload(ByteString.copyFrom(enc.encPayload()))
            .setEncIv(ByteString.copyFrom(enc.encIv()))
            .build();
        return Wa.Message.newBuilder().setEncCommentMessage(comment).build();
    }

    public static Wa.Message secretEncryptedMessage(
            String chatJid, String targetSenderJid, String targetMsgId,
            boolean targetFromMe,
            Wa.Message.SecretEncryptedMessage.SecretEncType type,
            MessageSecretCrypto.Encrypted enc) {
        Wa.Message.SecretEncryptedMessage secret =
            Wa.Message.SecretEncryptedMessage.newBuilder()
                .setTargetMessageKey(
                    messageKey(chatJid, targetSenderJid, targetMsgId, targetFromMe))
                .setEncPayload(ByteString.copyFrom(enc.encPayload()))
                .setEncIv(ByteString.copyFrom(enc.encIv()))
                .setSecretEncType(type)
                .build();
        return Wa.Message.newBuilder().setSecretEncryptedMessage(secret).build();
    }

    public static Wa.Message textWithMentions(String body, List<String> mentionedBareJids) {
        Wa.ContextInfo.Builder ctx = Wa.ContextInfo.newBuilder();
        for (String jid : mentionedBareJids) ctx.addMentionedJid(jid);
        Wa.Message.ExtendedTextMessage extended = Wa.Message.ExtendedTextMessage.newBuilder()
            .setText(body)
            .setContextInfo(ctx.build())
            .build();
        return Wa.Message.newBuilder().setExtendedTextMessage(extended).build();
    }

    /** AI rich response message from ordered submessages. */
    public static Wa.Message richResponseMessage(
            List<RichMessage.Submessage> submessages) {
        return RichMessage.build(submessages);
    }

    /** Rich message with a unified-response JSON payload. */
    public static Wa.Message richUnifiedMessage(
            String json, List<RichMessage.Submessage> fallback) {
        return RichMessage.buildUnified(json, fallback);
    }

    private static ByteString bs(byte[] b) {
        return b == null ? ByteString.EMPTY : ByteString.copyFrom(b);
    }

    public record ListRow(String rowId, String title, String description) {}

    public record ListSection(String title, List<ListRow> rows) {}

    public static Wa.Message listMessage(String title,
                                         String body,
                                         String footer,
                                         String buttonText,
                                         List<ListSection> sections) {
        Wa.Message.ListMessage.Builder b = Wa.Message.ListMessage.newBuilder()
            .setTitle(title)
            .setDescription(body)
            .setButtonText(buttonText)
            .setListType(Wa.Message.ListMessage.ListType.SINGLE_SELECT);
        if (footer != null && !footer.isEmpty()) b.setFooterText(footer);
        for (ListSection s : sections) {
            Wa.Message.ListMessage.Section.Builder sb = Wa.Message.ListMessage.Section.newBuilder();
            if (s.title() != null) sb.setTitle(s.title());
            for (ListRow r : s.rows()) {
                Wa.Message.ListMessage.Row.Builder rb = Wa.Message.ListMessage.Row.newBuilder();
                if (r.rowId() != null) rb.setRowId(r.rowId());
                if (r.title() != null) rb.setTitle(r.title());
                if (r.description() != null) rb.setDescription(r.description());
                sb.addRows(rb.build());
            }
            b.addSections(sb.build());
        }
        return Wa.Message.newBuilder().setListMessage(b.build()).build();
    }

    public record CtaButton(String name, String paramsJson) {

        public static CtaButton url(String displayText, String url) {
            return new CtaButton("cta_url",
                "{\"display_text\":\"" + escape(displayText)
              + "\",\"url\":\"" + escape(url)
              + "\",\"merchant_url\":\"" + escape(url) + "\"}");
        }

        public static CtaButton copy(String displayText, String copyCode) {
            return new CtaButton("cta_copy",
                "{\"display_text\":\"" + escape(displayText)
              + "\",\"copy_code\":\"" + escape(copyCode) + "\"}");
        }

        public static CtaButton call(String displayText, String phoneNumber) {
            return new CtaButton("cta_call",
                "{\"display_text\":\"" + escape(displayText)
              + "\",\"phone_number\":\"" + escape(phoneNumber) + "\"}");
        }

        public static CtaButton quickReply(String displayText, String id) {
            return new CtaButton("quick_reply",
                "{\"display_text\":\"" + escape(displayText)
              + "\",\"id\":\"" + escape(id) + "\"}");
        }

        public static CtaButton singleSelect(String displayText, List<ListSection> sections) {
            StringBuilder b = new StringBuilder("{\"title\":\"").append(escape(displayText));
            b.append("\",\"sections\":[");
            for (int i = 0; i < sections.size(); i++) {
                if (i > 0) b.append(",");
                ListSection s = sections.get(i);
                b.append("{\"title\":\"").append(escape(s.title() == null ? "" : s.title()));
                b.append("\",\"rows\":[");
                for (int j = 0; j < s.rows().size(); j++) {
                    if (j > 0) b.append(",");
                    ListRow r = s.rows().get(j);
                    b.append("{\"id\":\"").append(escape(r.rowId() == null ? "" : r.rowId()));
                    b.append("\",\"title\":\"").append(escape(r.title() == null ? "" : r.title()));
                    b.append("\",\"description\":\"").append(escape(r.description() == null ? "" : r.description()));
                    b.append("\"}");
                }
                b.append("]}");
            }
            b.append("]}");
            return new CtaButton("single_select", b.toString());
        }
    }

    public record CarouselCard(String title, String caption,
                               Wa.Message.ImageMessage imageHeader,
                               Wa.Message.VideoMessage videoHeader,
                               String footer,
                               List<CtaButton> buttons) {}

    public static Wa.Message interactiveCarousel(String body, String footer,
                                                 List<CarouselCard> cards) {
        Wa.Message.InteractiveMessage.CarouselMessage.Builder cm =
            Wa.Message.InteractiveMessage.CarouselMessage.newBuilder()
                .setMessageVersion(1);
        for (CarouselCard card : cards) {
            Wa.Message.InteractiveMessage.NativeFlowMessage.Builder nf =
                Wa.Message.InteractiveMessage.NativeFlowMessage.newBuilder()
                    .setMessageVersion(1);
            for (CtaButton btn : card.buttons()) {
                nf.addButtons(Wa.Message.InteractiveMessage.NativeFlowMessage.NativeFlowButton.newBuilder()
                    .setName(btn.name())
                    .setButtonParamsJson(btn.paramsJson())
                    .build());
            }
            Wa.Message.InteractiveMessage.Header.Builder hb = Wa.Message.InteractiveMessage.Header.newBuilder()
                .setTitle(card.title() == null ? "" : card.title())
                .setHasMediaAttachment(true);
            if (card.imageHeader() != null)       hb.setImageMessage(card.imageHeader());
            else if (card.videoHeader() != null)  hb.setVideoMessage(card.videoHeader());
            else throw new IllegalArgumentException("CarouselCard requires imageHeader or videoHeader");

            Wa.Message.InteractiveMessage.Builder cardMsg = Wa.Message.InteractiveMessage.newBuilder()
                .setHeader(hb.build())
                .setBody(Wa.Message.InteractiveMessage.Body.newBuilder()
                    .setText(card.caption() == null ? "" : card.caption())
                    .build())
                .setNativeFlowMessage(nf.build());
            if (card.footer() != null && !card.footer().isEmpty()) {
                cardMsg.setFooter(Wa.Message.InteractiveMessage.Footer.newBuilder()
                    .setText(card.footer()).build());
            }
            cm.addCards(cardMsg.build());
        }
        Wa.Message.InteractiveMessage.Builder im = Wa.Message.InteractiveMessage.newBuilder()
            .setCarouselMessage(cm.build());
        if (body != null && !body.isEmpty()) {
            im.setBody(Wa.Message.InteractiveMessage.Body.newBuilder().setText(body).build());
        }
        if (footer != null && !footer.isEmpty()) {
            im.setFooter(Wa.Message.InteractiveMessage.Footer.newBuilder().setText(footer).build());
        }
        return Wa.Message.newBuilder().setInteractiveMessage(im.build()).build();
    }

    public static Wa.Message interactiveCtaButtons(String body, String footer,
                                                   List<CtaButton> buttons) {
        return interactiveCtaButtons(body, footer, buttons, null);
    }

    public static Wa.Message interactiveCtaButtons(String body, String footer,
                                                   List<CtaButton> buttons,
                                                   Wa.Message.ImageMessage headerImage) {
        Wa.Message.InteractiveMessage.NativeFlowMessage.Builder nf =
            Wa.Message.InteractiveMessage.NativeFlowMessage.newBuilder()
                .setMessageVersion(1);
        for (CtaButton b : buttons) {
            nf.addButtons(Wa.Message.InteractiveMessage.NativeFlowMessage.NativeFlowButton.newBuilder()
                .setName(b.name())
                .setButtonParamsJson(b.paramsJson())
                .build());
        }
        Wa.Message.InteractiveMessage.Builder im = Wa.Message.InteractiveMessage.newBuilder()
            .setBody(Wa.Message.InteractiveMessage.Body.newBuilder().setText(body).build())
            .setNativeFlowMessage(nf.build());
        if (headerImage != null) {
            im.setHeader(Wa.Message.InteractiveMessage.Header.newBuilder()
                .setHasMediaAttachment(true)
                .setImageMessage(headerImage)
                .build());
        }
        if (footer != null && !footer.isEmpty()) {
            im.setFooter(Wa.Message.InteractiveMessage.Footer.newBuilder().setText(footer).build());
        }
        return Wa.Message.newBuilder().setInteractiveMessage(im.build()).build();
    }

    private static String escape(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"'  -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default   -> b.append(c);
            }
        }
        return b.toString();
    }

    public record QuickReplyButton(String buttonId, String displayText) {}

    /**
     * Reply buttons in the form current WhatsApp clients render: a
     * native-flow {@code interactiveMessage} of {@code quick_reply}
     * buttons. The legacy {@code buttonsMessage} proto below is dropped
     * by WhatsApp Web and not rendered by the phone apps, so the client
     * send path uses this instead.
     */
    public static Wa.Message replyButtonsMessage(String body, String footer,
                                                 List<QuickReplyButton> buttons) {
        if (buttons == null || buttons.isEmpty() || buttons.size() > 10) {
            throw new IllegalArgumentException(
                "reply buttons need 1-10 buttons");
        }
        List<CtaButton> flows = new java.util.ArrayList<>();
        for (QuickReplyButton qb : buttons) {
            flows.add(CtaButton.quickReply(qb.displayText(), qb.buttonId()));
        }
        return interactiveCtaButtons(body, footer, flows);
    }

    /**
     * A button list (dropdown) in the form the phone apps render: a
     * native-flow {@code single_select} button. The legacy
     * {@code listMessage} proto only renders on WhatsApp Web (and on
     * phones only from Meta-hosted businesses), and the server rejects
     * it in groups, so the client send path uses this everywhere.
     */
    public static Wa.Message buttonListMessage(String title, String body,
                                               String footer, String buttonText,
                                               List<ListSection> sections) {
        String text = (title == null || title.isBlank() ? "" : "*" + title + "*\n")
            + (body == null ? "" : body);
        return interactiveCtaButtons(text, footer,
            List.of(CtaButton.singleSelect(buttonText, sections)));
    }

    /** Legacy proto, kept for parsing/raw use; clients no longer render it. */
    public static Wa.Message buttonsMessage(String body, String footer,
                                            List<QuickReplyButton> buttons) {
        Wa.Message.ButtonsMessage.Builder b = Wa.Message.ButtonsMessage.newBuilder()
            .setContentText(body)
            .setHeaderType(Wa.Message.ButtonsMessage.HeaderType.EMPTY);
        if (footer != null && !footer.isEmpty()) b.setFooterText(footer);
        for (QuickReplyButton qb : buttons) {
            Wa.Message.ButtonsMessage.Button button = Wa.Message.ButtonsMessage.Button.newBuilder()
                .setButtonId(qb.buttonId())
                .setButtonText(Wa.Message.ButtonsMessage.Button.ButtonText.newBuilder()
                    .setDisplayText(qb.displayText())
                    .build())
                .setType(Wa.Message.ButtonsMessage.Button.Type.RESPONSE)
                .build();
            b.addButtons(button);
        }
        return Wa.Message.newBuilder().setButtonsMessage(b.build()).build();
    }

    public static Wa.Message videoMessage(
            String uploadedUrl, String directPath,
            byte[] mediaKey, byte[] fileSha256, byte[] fileEncSha256,
            long fileLength, String mimetype,
            String caption, int seconds, int width, int height) {
        Wa.Message.VideoMessage.Builder b = Wa.Message.VideoMessage.newBuilder()
            .setUrl(uploadedUrl)
            .setDirectPath(directPath)
            .setFileSha256(bs(fileSha256))
            .setFileLength(fileLength)
            .setMimetype(mimetype);
        if (mediaKey != null) {
            b.setMediaKey(bs(mediaKey)).setFileEncSha256(bs(fileEncSha256))
                .setMediaKeyTimestamp(System.currentTimeMillis() / 1000);
        }
        if (caption != null && !caption.isEmpty()) b.setCaption(caption);
        if (seconds > 0) b.setSeconds(seconds);
        if (width > 0)   b.setWidth(width);
        if (height > 0)  b.setHeight(height);
        return Wa.Message.newBuilder().setVideoMessage(b.build()).build();
    }

    public static Wa.Message videoMessage(
            String uploadedUrl, String directPath,
            byte[] mediaKey, byte[] fileSha256, byte[] fileEncSha256,
            long fileLength, String mimetype,
            String caption, int seconds, int width, int height,
            boolean gifPlayback, boolean ptv) {
        Wa.Message base = videoMessage(uploadedUrl, directPath, mediaKey,
            fileSha256, fileEncSha256, fileLength, mimetype, caption,
            seconds, width, height);
        Wa.Message.VideoMessage.Builder video =
            base.getVideoMessage().toBuilder();
        if (gifPlayback) video.setGifPlayback(true);
        if (ptv) {
            video.clearCaption();
            return Wa.Message.newBuilder().setPtvMessage(video.build()).build();
        }
        return Wa.Message.newBuilder().setVideoMessage(video.build()).build();
    }

    public static Wa.Message audioMessage(
            String uploadedUrl, String directPath,
            byte[] mediaKey, byte[] fileSha256, byte[] fileEncSha256,
            long fileLength, String mimetype,
            int seconds, boolean ptt) {
        Wa.Message.AudioMessage.Builder b = Wa.Message.AudioMessage.newBuilder()
            .setUrl(uploadedUrl)
            .setDirectPath(directPath)
            .setFileSha256(bs(fileSha256))
            .setFileLength(fileLength)
            .setMimetype(mimetype)
            .setPtt(ptt);
        if (mediaKey != null) {
            b.setMediaKey(bs(mediaKey)).setFileEncSha256(bs(fileEncSha256))
                .setMediaKeyTimestamp(System.currentTimeMillis() / 1000);
        }
        if (seconds > 0) b.setSeconds(seconds);
        return Wa.Message.newBuilder().setAudioMessage(b.build()).build();
    }

    public static Wa.Message documentMessage(
            String uploadedUrl, String directPath,
            byte[] mediaKey, byte[] fileSha256, byte[] fileEncSha256,
            long fileLength, String mimetype,
            String fileName, String title) {
        Wa.Message.DocumentMessage.Builder b = Wa.Message.DocumentMessage.newBuilder()
            .setUrl(uploadedUrl)
            .setDirectPath(directPath)
            .setFileSha256(bs(fileSha256))
            .setFileLength(fileLength)
            .setMimetype(mimetype);
        if (mediaKey != null) {
            b.setMediaKey(bs(mediaKey)).setFileEncSha256(bs(fileEncSha256))
                .setMediaKeyTimestamp(System.currentTimeMillis() / 1000);
        }
        if (fileName != null && !fileName.isEmpty()) b.setFileName(fileName);
        if (title != null && !title.isEmpty())       b.setTitle(title);
        return Wa.Message.newBuilder().setDocumentMessage(b.build()).build();
    }

    public static Wa.Message imageMessage(
            String uploadedUrl,
            String directPath,
            byte[] mediaKey,
            byte[] fileSha256,
            byte[] fileEncSha256,
            long fileLength,
            String mimetype,
            String caption) {
        Wa.Message.ImageMessage.Builder b = Wa.Message.ImageMessage.newBuilder()
            .setUrl(uploadedUrl)
            .setDirectPath(directPath)
            .setFileSha256(bs(fileSha256))
            .setFileLength(fileLength)
            .setMimetype(mimetype);
        if (mediaKey != null) {
            b.setMediaKey(bs(mediaKey)).setFileEncSha256(bs(fileEncSha256))
                .setMediaKeyTimestamp(System.currentTimeMillis() / 1000);
        }
        if (caption != null && !caption.isEmpty()) b.setCaption(caption);
        return Wa.Message.newBuilder().setImageMessage(b.build()).build();
    }

    public static Wa.Message stickerMessage(
            String uploadedUrl,
            String directPath,
            byte[] mediaKey,
            byte[] fileSha256,
            byte[] fileEncSha256,
            long fileLength,
            boolean isAnimated) {
        Wa.Message.StickerMessage.Builder b = Wa.Message.StickerMessage.newBuilder()
            .setUrl(uploadedUrl != null ? uploadedUrl : "")
            .setDirectPath(directPath != null ? directPath : "")
            .setFileSha256(bs(fileSha256))
            .setFileLength(fileLength)
            .setMimetype("image/webp")
            .setIsAnimated(isAnimated);
        if (mediaKey != null) {
            b.setMediaKey(bs(mediaKey)).setFileEncSha256(bs(fileEncSha256))
                .setMediaKeyTimestamp(System.currentTimeMillis() / 1000);
        }
        return Wa.Message.newBuilder().setStickerMessage(b.build()).build();
    }

    public static Wa.Message reply(String text,
                                   String quotedMsgId,
                                   String quotedSender,
                                   String quotedText) {
        Wa.Message quotedStub = Wa.Message.newBuilder()
            .setConversation(quotedText == null ? "" : quotedText)
            .build();
        Wa.ContextInfo.Builder ctx = Wa.ContextInfo.newBuilder()
            .setStanzaId(quotedMsgId)
            .setQuotedMessage(quotedStub);
        if (quotedSender != null && !quotedSender.isBlank()) {
            ctx.setParticipant(quotedSender);
        }
        Wa.Message.ExtendedTextMessage extended = Wa.Message.ExtendedTextMessage.newBuilder()
            .setText(text)
            .setContextInfo(ctx.build())
            .build();
        return Wa.Message.newBuilder().setExtendedTextMessage(extended).build();
    }

    public static Wa.Message quote(Wa.Message message, String quotedMsgId, String quotedSender, String quotedText) {
        if (message == null) return null;
        Wa.Message quotedStub = Wa.Message.newBuilder()
            .setConversation(quotedText == null ? "" : quotedText)
            .build();
        Wa.ContextInfo.Builder ctx = Wa.ContextInfo.newBuilder()
            .setStanzaId(quotedMsgId)
            .setQuotedMessage(quotedStub);
        if (quotedSender != null && !quotedSender.isBlank()) {
            ctx.setParticipant(quotedSender);
        }
        Wa.Message.Builder builder = message.toBuilder();
        if (message.hasInteractiveMessage()) {
            builder.setInteractiveMessage(message.getInteractiveMessage().toBuilder().setContextInfo(ctx.build()));
        } else if (message.hasExtendedTextMessage()) {
            builder.setExtendedTextMessage(message.getExtendedTextMessage().toBuilder().setContextInfo(ctx.build()));
        } else if (message.hasConversation()) {
            builder.setExtendedTextMessage(Wa.Message.ExtendedTextMessage.newBuilder()
                .setText(message.getConversation())
                .setContextInfo(ctx.build())
                .build())
                .clearConversation();
        }
        return builder.build();
    }

    public static Wa.Message edit(String chatJid,
                                  String targetMsgId,
                                  Wa.Message newContent,
                                  long timestampMs) {
        Wa.MessageKey key = Wa.MessageKey.newBuilder()
            .setFromMe(true)
            .setId(targetMsgId)
            .setRemoteJid(chatJid)
            .build();
        Wa.Message.ProtocolMessage protocol = Wa.Message.ProtocolMessage.newBuilder()
            .setKey(key)
            .setType(Wa.Message.ProtocolMessage.Type.MESSAGE_EDIT)
            .setEditedMessage(newContent)
            .setTimestampMs(timestampMs)
            .build();
        Wa.Message inner = Wa.Message.newBuilder().setProtocolMessage(protocol).build();
        Wa.Message.FutureProofMessage wrap = Wa.Message.FutureProofMessage.newBuilder()
            .setMessage(inner)
            .build();
        return Wa.Message.newBuilder().setEditedMessage(wrap).build();
    }

    public static Wa.Message revoke(String chatJid,
                                    String targetMsgId,
                                    String targetParticipant,
                                    boolean fromMe) {
        Wa.MessageKey.Builder key = Wa.MessageKey.newBuilder()
            .setRemoteJid(chatJid)
            .setFromMe(fromMe)
            .setId(targetMsgId);
        if (!fromMe && targetParticipant != null && !targetParticipant.isBlank()) {
            key.setParticipant(targetParticipant);
        }
        Wa.Message.ProtocolMessage protocol = Wa.Message.ProtocolMessage.newBuilder()
            .setKey(key.build())
            .setType(Wa.Message.ProtocolMessage.Type.REVOKE)
            .build();
        return Wa.Message.newBuilder().setProtocolMessage(protocol).build();
    }

    public static Wa.Message reaction(String chatJid,
                                      String targetMsgId,
                                      String targetParticipant,
                                      boolean fromMe,
                                      String emoji,
                                      long timestampMs) {
        Wa.MessageKey.Builder key = Wa.MessageKey.newBuilder()
            .setRemoteJid(chatJid)
            .setFromMe(fromMe)
            .setId(targetMsgId);
        // Omit participant for own messages (see messageKey).
        if (!fromMe && targetParticipant != null) {
            key.setParticipant(targetParticipant);
        }

        Wa.Message.ReactionMessage reaction = Wa.Message.ReactionMessage.newBuilder()
            .setKey(key.build())
            .setText(emoji == null ? "" : emoji)
            .setSenderTimestampMs(timestampMs)
            .build();
        return Wa.Message.newBuilder().setReactionMessage(reaction).build();
    }

    /**
     * Wraps an interactive/buttons/list message in viewOnceMessage.
     * WhatsApp clients silently drop unwrapped interactive messages in
     * direct chats (server still ACKs); Baileys wraps them the same way.
     */
    public static Wa.Message viewOnce(Wa.Message inner) {
        return Wa.Message.newBuilder()
            .setViewOnceMessage(Wa.Message.FutureProofMessage.newBuilder()
                .setMessage(inner).build())
            .build();
    }

    public static Wa.Message deviceSent(String destinationJid, Wa.Message inner) {
        return Wa.Message.newBuilder()
            .setDeviceSentMessage(Wa.Message.DeviceSentMessage.newBuilder()
                .setDestinationJid(destinationJid)
                .setMessage(inner)
                .build())
            .build();
    }
}
