package id.jawa.feature.interactive;

import com.google.protobuf.ByteString;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.proto.Wa;
import id.jawa.protocol.crypto.Bytes;
import id.jawa.protocol.crypto.Sha256;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Locale;

/**
 * Builders for the newer interactive message family: hydrated templates,
 * catalog native-flow buttons, extended polls (V6 end time / hidden voters /
 * add-option), quizzes, image polls, and calendar events with RSVP.
 *
 * <p>Wire shapes follow current WhatsApp Web as implemented by Baileys
 * 7.2.x and whatsmeow: ordinary polls ride {@code pollCreationMessageV3},
 * quizzes {@code pollCreationMessageV5}, and polls with an end time, hidden
 * voter names, or add-option {@code pollCreationMessageV6} (field 119).
 * Image-poll option images are separate
 * {@code pollCreationOptionImageMessage} children linked to the poll by a
 * {@code MEDIA_POLL} message association.</p>
 */
public final class InteractiveMessages {

    private InteractiveMessages() {}

    // ---- Template ---------------------------------------------------------

    public sealed interface TemplateButton
            permits TemplateButton.QuickReply, TemplateButton.Url,
                    TemplateButton.Call {
        record QuickReply(String displayText, String id) implements TemplateButton {}
        record Url(String displayText, String url) implements TemplateButton {}
        record Call(String displayText, String phoneNumber) implements TemplateButton {}

        static TemplateButton quickReply(String displayText, String id) {
            return new QuickReply(displayText, id);
        }
        static TemplateButton url(String displayText, String url) {
            return new Url(displayText, url);
        }
        static TemplateButton call(String displayText, String phoneNumber) {
            return new Call(displayText, phoneNumber);
        }
    }

    /**
     * Hydrated four-row template: optional title text, body, footer, and
     * quick-reply / URL / call buttons. {@code templateId} may be null.
     */
    public static Wa.Message templateMessage(String title, String body,
                                             String footer, String templateId,
                                             List<TemplateButton> buttons) {
        if (body == null || body.isBlank()) {
            throw new IllegalArgumentException("template body is required");
        }
        Wa.Message.TemplateMessage.HydratedFourRowTemplate.Builder t =
            Wa.Message.TemplateMessage.HydratedFourRowTemplate.newBuilder()
                .setHydratedContentText(body);
        if (title != null && !title.isEmpty()) t.setHydratedTitleText(title);
        if (footer != null && !footer.isEmpty()) t.setHydratedFooterText(footer);
        if (templateId != null && !templateId.isEmpty()) t.setTemplateId(templateId);
        int index = 0;
        for (TemplateButton button : buttons == null ? List.<TemplateButton>of() : buttons) {
            Wa.HydratedTemplateButton.Builder b =
                Wa.HydratedTemplateButton.newBuilder().setIndex(index++);
            switch (button) {
                case TemplateButton.QuickReply q -> b.setQuickReplyButton(
                    Wa.HydratedTemplateButton.HydratedQuickReplyButton.newBuilder()
                        .setDisplayText(q.displayText()).setId(q.id()).build());
                case TemplateButton.Url u -> b.setUrlButton(
                    Wa.HydratedTemplateButton.HydratedURLButton.newBuilder()
                        .setDisplayText(u.displayText()).setUrl(u.url()).build());
                case TemplateButton.Call c -> b.setCallButton(
                    Wa.HydratedTemplateButton.HydratedCallButton.newBuilder()
                        .setDisplayText(c.displayText())
                        .setPhoneNumber(c.phoneNumber()).build());
            }
            t.addHydratedButtons(b.build());
        }
        Wa.Message.TemplateMessage.Builder template =
            Wa.Message.TemplateMessage.newBuilder().setHydratedFourRowTemplate(t.build());
        if (templateId != null && !templateId.isEmpty()) {
            template.setTemplateId(templateId);
        }
        return Wa.Message.newBuilder().setTemplateMessage(template.build()).build();
    }

    // ---- Catalog native-flow buttons --------------------------------------

    /** {@code cta_catalog} button opening a business catalog. */
    public static MessageEncoder.CtaButton catalogButton(String displayText,
                                                         String businessJid) {
        return new MessageEncoder.CtaButton("cta_catalog",
            "{\"display_text\":\"" + escape(displayText)
            + "\",\"business_phone_number\":\"" + escape(bareUser(businessJid))
            + "\"}");
    }

    /** {@code catalog_message} button opening a business catalog. */
    public static MessageEncoder.CtaButton catalogMessageButton(String displayText,
                                                                String businessJid) {
        return new MessageEncoder.CtaButton("catalog_message",
            "{\"display_text\":\"" + escape(displayText)
            + "\",\"business_phone_number\":\"" + escape(bareUser(businessJid))
            + "\"}");
    }

    public record GalaxyFlow(String flowId, String flowToken, String cta,
                             String mode, String messageVersion, String action,
                             String screen, Map<String, String> screenParams,
                             String flowName, String flowJsonVersion,
                             String dataApiVersion, String dataApiProtocol,
                             List<String> categories) {
        public GalaxyFlow {
            if (flowId == null || flowId.isBlank()) {
                throw new IllegalArgumentException("flowId is required");
            }
            if (flowToken == null || flowToken.isBlank()) {
                throw new IllegalArgumentException("flowToken is required");
            }
            if (cta == null || cta.isBlank()) {
                throw new IllegalArgumentException("flow cta is required");
            }
            mode = mode == null || mode.isBlank() ? "published" : mode;
            if (!mode.equals("published") && !mode.equals("draft")) {
                throw new IllegalArgumentException("flow mode must be published or draft");
            }
            messageVersion = messageVersion == null || messageVersion.isBlank()
                ? "3" : messageVersion;
            action = action == null || action.isBlank() ? "navigate" : action;
            if (!action.equals("navigate") && !action.equals("data_exchange")) {
                throw new IllegalArgumentException(
                    "flow action must be navigate or data_exchange");
            }
            screenParams = screenParams == null ? Map.of() : Map.copyOf(screenParams);
            flowName = flowName == null || flowName.isBlank() ? cta : flowName;
            flowJsonVersion = flowJsonVersion == null || flowJsonVersion.isBlank()
                ? "201" : flowJsonVersion;
            dataApiVersion = dataApiVersion == null || dataApiVersion.isBlank()
                ? "v2" : dataApiVersion;
            dataApiProtocol = dataApiProtocol == null || dataApiProtocol.isBlank()
                ? "v2" : dataApiProtocol;
            categories = categories == null ? List.of() : List.copyOf(categories);
        }

        public GalaxyFlow(String flowId, String flowToken, String cta) {
            this(flowId, flowToken, cta, null, null, null, null, null,
                null, null, null, null, null);
        }

        public static GalaxyFlow navigate(String flowId, String flowToken,
                                          String cta, String screen) {
            return navigate(flowId, flowToken, cta, screen, null);
        }

        public static GalaxyFlow navigate(String flowId, String flowToken,
                                          String cta, String screen,
                                          Map<String, String> screenParams) {
            if (screen == null || screen.isBlank()) {
                throw new IllegalArgumentException("flow screen is required");
            }
            return new GalaxyFlow(flowId, flowToken, cta, null, null,
                "navigate", screen, screenParams, null, null, null, null, null);
        }

        public static GalaxyFlow dataExchange(String flowId, String flowToken,
                                              String cta) {
            return new GalaxyFlow(flowId, flowToken, cta, null, null,
                "data_exchange", null, null, null, null, null, null, null);
        }

        public GalaxyFlow withMode(String mode) {
            return new GalaxyFlow(flowId, flowToken, cta, mode, messageVersion,
                action, screen, screenParams, flowName, flowJsonVersion,
                dataApiVersion, dataApiProtocol, categories);
        }

        public String paramsJson() {
            StringBuilder b = new StringBuilder("{");
            b.append("\"mode\":\"").append(escape(mode)).append("\",");
            b.append("\"flow_message_version\":\"")
                .append(escape(messageVersion)).append("\",");
            b.append("\"flow_token\":\"").append(escape(flowToken)).append("\",");
            b.append("\"flow_id\":\"").append(escape(flowId)).append("\",");
            b.append("\"flow_cta\":\"").append(escape(cta)).append("\",");
            b.append("\"flow_action\":\"").append(escape(action)).append("\"");
            if (screen != null && !screen.isBlank()) {
                b.append(",\"flow_action_payload\":{\"screen\":\"")
                    .append(escape(screen)).append("\"");
                if (!screenParams.isEmpty()) {
                    b.append(",\"data\":{");
                    boolean first = true;
                    for (Map.Entry<String, String> e : screenParams.entrySet()) {
                        if (!first) b.append(",");
                        first = false;
                        b.append("\"").append(escape(e.getKey())).append("\":\"")
                            .append(escape(e.getValue())).append("\"");
                    }
                    b.append("}");
                }
                b.append("}");
            }
            b.append(",\"flow_metadata\":{");
            b.append("\"flow_json_version\":\"")
                .append(escape(flowJsonVersion)).append("\",");
            b.append("\"data_api_protocol\":\"")
                .append(escape(dataApiProtocol)).append("\",");
            b.append("\"flow_name\":\"").append(escape(flowName)).append("\",");
            b.append("\"data_api_version\":\"")
                .append(escape(dataApiVersion)).append("\",");
            b.append("\"categories\":[");
            for (int i = 0; i < categories.size(); i++) {
                if (i > 0) b.append(",");
                b.append("\"").append(escape(categories.get(i))).append("\"");
            }
            b.append("]}}");
            return b.toString();
        }
    }

    public static MessageEncoder.CtaButton galaxyButton(GalaxyFlow flow) {
        if (flow == null) {
            throw new IllegalArgumentException("flow is required");
        }
        return new MessageEncoder.CtaButton("galaxy_message", flow.paramsJson());
    }

    public static Wa.Message galaxyMessage(String body, String footer,
                                           GalaxyFlow flow) {
        return galaxyMessage(body, footer, flow, null);
    }

    public static Wa.Message galaxyMessage(String body, String footer,
                                           GalaxyFlow flow,
                                           Wa.Message.ImageMessage headerImage) {
        if (body == null || body.isBlank()) {
            throw new IllegalArgumentException("galaxy message body is required");
        }
        return MessageEncoder.interactiveCtaButtons(body, footer,
            List.of(galaxyButton(flow)), headerImage);
    }

    private static String bareUser(String jid) {
        if (jid == null) return "";
        int at = jid.indexOf('@');
        String user = at >= 0 ? jid.substring(0, at) : jid;
        int colon = user.indexOf(':');
        return colon >= 0 ? user.substring(0, colon) : user;
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    // ---- Polls: V6, quiz, image, add-option -------------------------------

    /**
     * Extended poll options. Any of {@code endTimeMs},
     * {@code hideParticipantName}, or {@code allowAddOption} moves the poll
     * to the V6 slot; otherwise it stays a plain V3 poll.
     */
    public record PollOptions(long endTimeMs, boolean hideParticipantName,
                              boolean allowAddOption) {
        public static final PollOptions NONE = new PollOptions(0, false, false);
        public boolean extended() {
            return endTimeMs > 0 || hideParticipantName || allowAddOption;
        }
    }

    public static Wa.Message pollMessage(String name, List<String> options,
                                         int selectableCount,
                                         PollOptions pollOptions) {
        return pollMessage(name, options, selectableCount, pollOptions,
            Bytes.random(32));
    }

    public static Wa.Message pollMessage(String name, List<String> options,
                                         int selectableCount,
                                         PollOptions pollOptions,
                                         byte[] messageSecret) {
        validatePoll(name, options, selectableCount);
        Wa.Message.PollCreationMessage.Builder pcm = basePoll(name, options,
            selectableCount);
        PollOptions opts = pollOptions == null ? PollOptions.NONE : pollOptions;
        if (opts.endTimeMs() > 0) pcm.setEndTime(opts.endTimeMs());
        if (opts.hideParticipantName()) pcm.setHideParticipantName(true);
        if (opts.allowAddOption()) pcm.setAllowAddOption(true);
        Wa.Message.Builder mb = withSecret(messageSecret);
        if (opts.extended()) {
            mb.setPollCreationMessageV6(pcm.build());
        } else {
            mb.setPollCreationMessageV3(pcm.build());
        }
        return mb.build();
    }

    /** Quiz poll (V5): single selectable answer with a correct option. */
    public static Wa.Message quizMessage(String name, List<String> options,
                                         String correctAnswer) {
        return quizMessage(name, options, correctAnswer, Bytes.random(32));
    }

    public static Wa.Message quizMessage(String name, List<String> options,
                                         String correctAnswer,
                                         byte[] messageSecret) {
        validatePoll(name, options, 1);
        if (correctAnswer == null || !options.contains(correctAnswer)) {
            throw new IllegalArgumentException(
                "correctAnswer must be one of the options");
        }
        Wa.Message.PollCreationMessage pcm = basePoll(name, options, 1)
            .setPollType(Wa.Message.PollType.QUIZ)
            .setCorrectAnswer(Wa.Message.PollCreationMessage.Option.newBuilder()
                .setOptionName(correctAnswer).build())
            .build();
        return withSecret(messageSecret).setPollCreationMessageV5(pcm).build();
    }

    public record ImagePollOption(String name, Wa.Message.ImageMessage image) {}

    /**
     * Image poll creation (V3, {@code pollContentType=IMAGE}). Each option
     * carries the wire {@code optionHash} derived from its name and image
     * file hash; send {@link #imagePollOptionMessage} children for the
     * images themselves, associated with this poll's message key.
     */
    public static Wa.Message imagePollMessage(String name,
                                              List<ImagePollOption> options,
                                              int selectableCount) {
        return imagePollMessage(name, options, selectableCount, Bytes.random(32));
    }

    public static Wa.Message imagePollMessage(String name,
                                              List<ImagePollOption> options,
                                              int selectableCount,
                                              byte[] messageSecret) {
        if (options == null) throw new IllegalArgumentException("options required");
        validatePoll(name, options.stream().map(ImagePollOption::name).toList(),
            selectableCount);
        Wa.Message.PollCreationMessage.Builder pcm =
            Wa.Message.PollCreationMessage.newBuilder()
                .setName(name)
                .setSelectableOptionsCount(selectableCount)
                .setPollContentType(Wa.Message.PollContentType.IMAGE);
        for (ImagePollOption option : options) {
            if (option.image() == null) {
                throw new IllegalArgumentException(
                    "image poll option needs an image: " + option.name());
            }
            pcm.addOptions(Wa.Message.PollCreationMessage.Option.newBuilder()
                .setOptionName(option.name())
                .setOptionHash(imageOptionHash(option.name(),
                    option.image().getFileSha256().toByteArray()))
                .build());
        }
        return withSecret(messageSecret)
            .setPollCreationMessageV3(pcm.build()).build();
    }

    /**
     * Wire hash for an image-poll option:
     * {@code lowerHex(SHA-256(lowerHex(SHA-256(name)) + base64(fileSha256)))}.
     */
    public static String imageOptionHash(String optionName, byte[] fileSha256) {
        String nameHash = Bytes.toHex(Sha256.hash(
            optionName.getBytes(StandardCharsets.UTF_8))).toLowerCase(Locale.ROOT);
        String imageHash = Base64.getEncoder().encodeToString(
            fileSha256 == null ? new byte[0] : fileSha256);
        return Bytes.toHex(Sha256.hash(
            (nameHash + imageHash).getBytes(StandardCharsets.UTF_8)))
            .toLowerCase(Locale.ROOT);
    }

    /**
     * One image-poll option image child, associated with the parent poll
     * through a {@code MEDIA_POLL} message association.
     */
    public static Wa.Message imagePollOptionMessage(
            String chatJid, String pollSenderJid, String pollMsgId,
            boolean pollFromMe, int optionIndex,
            Wa.Message.ImageMessage image) {
        Wa.MessageAssociation association = Wa.MessageAssociation.newBuilder()
            .setAssociationType(Wa.MessageAssociation.AssociationType.MEDIA_POLL)
            .setParentMessageKey(MessageEncoder.messageKey(
                chatJid, pollSenderJid, pollMsgId, pollFromMe))
            .setMessageIndex(optionIndex)
            .build();
        Wa.Message inner = Wa.Message.newBuilder()
            .setImageMessage(image)
            .setMessageContextInfo(Wa.MessageContextInfo.newBuilder()
                .setMessageAssociation(association).build())
            .build();
        return Wa.Message.newBuilder()
            .setPollCreationOptionImageMessage(
                Wa.Message.FutureProofMessage.newBuilder()
                    .setMessage(inner).build())
            .build();
    }

    /** Adds one option to an existing poll ({@code pollAddOptionMessage}). */
    public static Wa.Message pollAddOptionMessage(
            String chatJid, String pollSenderJid, String pollMsgId,
            boolean pollFromMe, String optionName) {
        if (optionName == null || optionName.isBlank()
                || optionName.length() > 2500) {
            throw new IllegalArgumentException("invalid poll option name");
        }
        return Wa.Message.newBuilder()
            .setPollAddOptionMessage(Wa.Message.PollAddOptionMessage.newBuilder()
                .setPollCreationMessageKey(MessageEncoder.messageKey(
                    chatJid, pollSenderJid, pollMsgId, pollFromMe))
                .setAddOption(Wa.Message.PollCreationMessage.Option.newBuilder()
                    .setOptionName(optionName).build())
                .build())
            .build();
    }

    private static Wa.Message.PollCreationMessage.Builder basePoll(
            String name, List<String> options, int selectableCount) {
        Wa.Message.PollCreationMessage.Builder pcm =
            Wa.Message.PollCreationMessage.newBuilder()
                .setName(name)
                .setSelectableOptionsCount(selectableCount)
                .setPollContentType(Wa.Message.PollContentType.TEXT);
        for (String option : options) {
            pcm.addOptions(Wa.Message.PollCreationMessage.Option.newBuilder()
                .setOptionName(option).build());
        }
        return pcm;
    }

    private static void validatePoll(String name, List<String> options,
                                     int selectableCount) {
        if (name == null || name.isBlank() || name.length() > 5000) {
            throw new IllegalArgumentException("invalid poll name");
        }
        if (options == null || options.size() < 2 || options.size() > 12) {
            throw new IllegalArgumentException("poll needs 2-12 options");
        }
        if (options.stream().anyMatch(o -> o == null || o.isBlank()
                || o.length() > 2500)) {
            throw new IllegalArgumentException("invalid poll option");
        }
        if (options.stream().distinct().count() != options.size()) {
            throw new IllegalArgumentException("duplicate poll options");
        }
        if (selectableCount < 0 || selectableCount > options.size()) {
            throw new IllegalArgumentException("invalid selectableOptionsCount");
        }
    }

    private static Wa.Message.Builder withSecret(byte[] messageSecret) {
        if (messageSecret == null || messageSecret.length != 32) {
            throw new IllegalArgumentException("messageSecret must be 32 bytes");
        }
        return Wa.Message.newBuilder().setMessageContextInfo(
            Wa.MessageContextInfo.newBuilder()
                .setMessageSecret(ByteString.copyFrom(messageSecret)).build());
    }

    // ---- Events / RSVP ------------------------------------------------------

    public record EventDetails(String name, String description,
                               long startTimeSec, long endTimeSec,
                               String joinLink, boolean extraGuestsAllowed,
                               boolean hasReminder, long reminderOffsetSec) {
        public EventDetails(String name, String description, long startTimeSec) {
            this(name, description, startTimeSec, 0, null, false, false, 0);
        }
    }

    /** Calendar event creation with a fresh message secret for RSVPs. */
    public static Wa.Message eventMessage(EventDetails event) {
        return eventMessage(event, Bytes.random(32));
    }

    public static Wa.Message eventMessage(EventDetails event,
                                          byte[] messageSecret) {
        if (event == null || event.name() == null || event.name().isBlank()) {
            throw new IllegalArgumentException("event name is required");
        }
        if (event.startTimeSec() <= 0) {
            throw new IllegalArgumentException("event startTime is required");
        }
        Wa.Message.EventMessage.Builder b = Wa.Message.EventMessage.newBuilder()
            .setName(event.name())
            .setStartTime(event.startTimeSec())
            .setExtraGuestsAllowed(event.extraGuestsAllowed())
            .setHasReminder(event.hasReminder());
        if (event.description() != null && !event.description().isEmpty()) {
            b.setDescription(event.description());
        }
        if (event.endTimeSec() > 0) b.setEndTime(event.endTimeSec());
        if (event.joinLink() != null && !event.joinLink().isEmpty()) {
            b.setJoinLink(event.joinLink());
        }
        if (event.reminderOffsetSec() > 0) {
            b.setReminderOffsetSec(event.reminderOffsetSec());
        }
        return withSecret(messageSecret).setEventMessage(b.build()).build();
    }

    public enum Rsvp {
        GOING(Wa.Message.EventResponseMessage.EventResponseType.GOING),
        NOT_GOING(Wa.Message.EventResponseMessage.EventResponseType.NOT_GOING),
        MAYBE(Wa.Message.EventResponseMessage.EventResponseType.MAYBE);

        private final Wa.Message.EventResponseMessage.EventResponseType type;
        Rsvp(Wa.Message.EventResponseMessage.EventResponseType type) {
            this.type = type;
        }
        public Wa.Message.EventResponseMessage.EventResponseType type() {
            return type;
        }
    }

    /** Plain-text summary for incoming poll/quiz/event/template messages. */
    public static String plainText(Wa.Message message) {
        if (message == null) return null;
        Wa.Message.PollCreationMessage poll = null;
        String kind = "Poll";
        if (message.hasPollCreationMessageV6()) {
            poll = message.getPollCreationMessageV6();
        } else if (message.hasPollCreationMessageV5()) {
            poll = message.getPollCreationMessageV5();
            kind = "Quiz";
        } else if (message.hasPollCreationMessageV3()) {
            poll = message.getPollCreationMessageV3();
        } else if (message.hasPollCreationMessageV2()) {
            poll = message.getPollCreationMessageV2();
        } else if (message.hasPollCreationMessage()) {
            poll = message.getPollCreationMessage();
        } else if (message.hasPollCreationMessageV4()
                && message.getPollCreationMessageV4().hasMessage()) {
            return plainText(message.getPollCreationMessageV4().getMessage());
        }
        if (poll != null) {
            if (poll.getPollType() == Wa.Message.PollType.QUIZ) kind = "Quiz";
            return "[" + kind + "] " + poll.getName();
        }
        if (message.hasPollAddOptionMessage()) {
            return "[Poll option] "
                + message.getPollAddOptionMessage().getAddOption().getOptionName();
        }
        if (message.hasEventMessage()) {
            var event = message.getEventMessage();
            return "[Event] " + event.getName()
                + (event.hasDescription() && !event.getDescription().isEmpty()
                    ? " - " + event.getDescription() : "");
        }
        if (message.hasTemplateMessage()) {
            var template = message.getTemplateMessage();
            if (template.hasHydratedFourRowTemplate()) {
                return template.getHydratedFourRowTemplate()
                    .getHydratedContentText();
            }
            if (template.hasHydratedTemplate()) {
                return template.getHydratedTemplate().getHydratedContentText();
            }
        }
        return null;
    }

    /** Plaintext RSVP payload; encrypt it with the event message secret. */
    public static Wa.Message.EventResponseMessage eventResponse(Rsvp rsvp,
                                                                int extraGuests) {
        return Wa.Message.EventResponseMessage.newBuilder()
            .setResponse(rsvp.type())
            .setTimestampMs(System.currentTimeMillis())
            .setExtraGuestCount(Math.max(0, extraGuests))
            .build();
    }
}
