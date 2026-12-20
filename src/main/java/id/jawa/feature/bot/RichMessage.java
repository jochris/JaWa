package id.jawa.feature.bot;

import com.google.protobuf.ByteString;
import id.jawa.proto.Wa;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Builder and parser for WhatsApp AI rich response messages
 * ({@code AIRichResponseMessage}, the payload Meta AI answers with and
 * clients can also send). Submessages render in order: text, code, table,
 * inline/grid images, latex, maps, dynamic media, and content items.
 */
public final class RichMessage {

    private RichMessage() {}

    /** One rich submessage; build via the static factories. */
    public record Submessage(Wa.AIRichResponseSubMessage proto) {
        public static Submessage text(String text) {
            return new Submessage(Wa.AIRichResponseSubMessage.newBuilder()
                .setMessageType(Wa.AIRichResponseSubMessageType.AI_RICH_RESPONSE_TEXT)
                .setMessageText(text == null ? "" : text).build());
        }

        public static Submessage code(String language, String code) {
            return new Submessage(Wa.AIRichResponseSubMessage.newBuilder()
                .setMessageType(Wa.AIRichResponseSubMessageType.AI_RICH_RESPONSE_CODE)
                .setCodeMetadata(Wa.AIRichResponseCodeMetadata.newBuilder()
                    .setCodeLanguage(language == null ? "" : language)
                    .addCodeBlocks(Wa.AIRichResponseCodeMetadata
                        .AIRichResponseCodeBlock.newBuilder()
                        .setHighlightType(Wa.AIRichResponseCodeMetadata
                            .AIRichResponseCodeHighlightType
                            .AI_RICH_RESPONSE_CODE_HIGHLIGHT_DEFAULT)
                        .setCodeContent(code == null ? "" : code)))
                .build());
        }

        /** Table with an optional heading row; rows are lists of cells. */
        public static Submessage table(String title, List<List<String>> rows,
                                       boolean firstRowHeading) {
            Wa.AIRichResponseTableMetadata.Builder table =
                Wa.AIRichResponseTableMetadata.newBuilder();
            if (title != null && !title.isEmpty()) table.setTitle(title);
            for (int i = 0; i < rows.size(); i++) {
                table.addRows(Wa.AIRichResponseTableMetadata
                    .AIRichResponseTableRow.newBuilder()
                    .addAllItems(rows.get(i))
                    .setIsHeading(firstRowHeading && i == 0));
            }
            return new Submessage(Wa.AIRichResponseSubMessage.newBuilder()
                .setMessageType(Wa.AIRichResponseSubMessageType.AI_RICH_RESPONSE_TABLE)
                .setTableMetadata(table).build());
        }

        public static Submessage inlineImage(String imageUrl, String caption,
                                             String tapLinkUrl) {
            Wa.AIRichResponseInlineImageMetadata.Builder image =
                Wa.AIRichResponseInlineImageMetadata.newBuilder()
                    .setImageUrl(Wa.AIRichResponseImageURL.newBuilder()
                        .setImagePreviewUrl(imageUrl == null ? "" : imageUrl)
                        .setImageHighResUrl(imageUrl == null ? "" : imageUrl));
            if (caption != null) image.setImageText(caption);
            if (tapLinkUrl != null) image.setTapLinkUrl(tapLinkUrl);
            return new Submessage(Wa.AIRichResponseSubMessage.newBuilder()
                .setMessageType(
                    Wa.AIRichResponseSubMessageType.AI_RICH_RESPONSE_INLINE_IMAGE)
                .setImageMetadata(image).build());
        }

        public static Submessage gridImages(List<String> imageUrls) {
            Wa.AIRichResponseGridImageMetadata.Builder grid =
                Wa.AIRichResponseGridImageMetadata.newBuilder();
            for (String url : imageUrls) {
                grid.addImageUrls(Wa.AIRichResponseImageURL.newBuilder()
                    .setImagePreviewUrl(url).setImageHighResUrl(url));
            }
            if (!imageUrls.isEmpty()) {
                grid.setGridImageUrl(Wa.AIRichResponseImageURL.newBuilder()
                    .setImagePreviewUrl(imageUrls.get(0))
                    .setImageHighResUrl(imageUrls.get(0)));
            }
            return new Submessage(Wa.AIRichResponseSubMessage.newBuilder()
                .setMessageType(
                    Wa.AIRichResponseSubMessageType.AI_RICH_RESPONSE_GRID_IMAGE)
                .setGridImageMetadata(grid).build());
        }

        public static Submessage latex(String text, List<String> expressions) {
            Wa.AIRichResponseLatexMetadata.Builder latex =
                Wa.AIRichResponseLatexMetadata.newBuilder()
                    .setText(text == null ? "" : text);
            for (String expression : expressions) {
                latex.addExpressions(Wa.AIRichResponseLatexMetadata
                    .AIRichResponseLatexExpression.newBuilder()
                    .setLatexExpression(expression));
            }
            return new Submessage(Wa.AIRichResponseSubMessage.newBuilder()
                .setMessageType(Wa.AIRichResponseSubMessageType.AI_RICH_RESPONSE_LATEX)
                .setLatexMetadata(latex).build());
        }

        public static Submessage map(double centerLatitude, double centerLongitude,
                                     List<Wa.AIRichResponseMapMetadata
                                         .AIRichResponseMapAnnotation> annotations) {
            return new Submessage(Wa.AIRichResponseSubMessage.newBuilder()
                .setMessageType(Wa.AIRichResponseSubMessageType.AI_RICH_RESPONSE_MAP)
                .setMapMetadata(Wa.AIRichResponseMapMetadata.newBuilder()
                    .setCenterLatitude(centerLatitude)
                    .setCenterLongitude(centerLongitude)
                    .addAllAnnotations(annotations))
                .build());
        }

        public static Submessage dynamic(String url, boolean gif) {
            return new Submessage(Wa.AIRichResponseSubMessage.newBuilder()
                .setMessageType(
                    Wa.AIRichResponseSubMessageType.AI_RICH_RESPONSE_DYNAMIC)
                .setDynamicMetadata(Wa.AIRichResponseDynamicMetadata.newBuilder()
                    .setType(gif
                        ? Wa.AIRichResponseDynamicMetadata
                            .AIRichResponseDynamicMetadataType
                            .AI_RICH_RESPONSE_DYNAMIC_METADATA_TYPE_GIF
                        : Wa.AIRichResponseDynamicMetadata
                            .AIRichResponseDynamicMetadataType
                            .AI_RICH_RESPONSE_DYNAMIC_METADATA_TYPE_IMAGE)
                    .setUrl(url == null ? "" : url))
                .build());
        }

        public static Submessage raw(Wa.AIRichResponseSubMessage proto) {
            return new Submessage(proto);
        }
    }

    /** Builds a rich response message from ordered submessages. */
    public static Wa.Message build(List<Submessage> submessages) {
        Wa.AIRichResponseMessage.Builder rich = Wa.AIRichResponseMessage.newBuilder()
            .setMessageType(Wa.AIRichResponseMessageType.AI_RICH_RESPONSE_TYPE_STANDARD);
        for (Submessage sub : submessages) rich.addSubmessages(sub.proto());
        return Wa.Message.newBuilder().setRichResponseMessage(rich).build();
    }

    /** Rich message with a unified-response JSON payload (Meta AI style). */
    public static Wa.Message buildUnified(String json, List<Submessage> fallback) {
        Wa.Message base = build(fallback == null ? List.of() : fallback);
        return base.toBuilder().setRichResponseMessage(
            base.getRichResponseMessage().toBuilder()
                .setUnifiedResponse(Wa.AIRichResponseUnifiedResponse.newBuilder()
                    .setData(ByteString.copyFromUtf8(json == null ? "" : json))))
            .build();
    }

    /**
     * Parsed rich response: flattened plain text plus the structured
     * submessages and unified payload (JSON text when present, whether it
     * arrived raw or base64-encoded).
     */
    public record Parsed(String text,
                         List<Wa.AIRichResponseSubMessage> submessages,
                         String unifiedJson,
                         byte[] unifiedRaw,
                         String botResponseId) {
        public boolean isRich() {
            return !submessages.isEmpty() || unifiedRaw != null;
        }
    }

    /** Unwraps edit/bot/ephemeral containers down to the content message. */
    public static Wa.Message unwrap(Wa.Message message) {
        Wa.Message current = message;
        for (int depth = 0; current != null && depth < 8; depth++) {
            if (current.hasBotInvokeMessage()
                    && current.getBotInvokeMessage().hasMessage()) {
                current = current.getBotInvokeMessage().getMessage();
            } else if (current.hasBotForwardedMessage()
                    && current.getBotForwardedMessage().hasMessage()) {
                current = current.getBotForwardedMessage().getMessage();
            } else if (current.hasEphemeralMessage()
                    && current.getEphemeralMessage().hasMessage()) {
                current = current.getEphemeralMessage().getMessage();
            } else if (current.hasEditedMessage()
                    && current.getEditedMessage().hasMessage()) {
                Wa.Message inner = current.getEditedMessage().getMessage();
                if (inner.hasProtocolMessage()
                        && inner.getProtocolMessage().hasEditedMessage()) {
                    current = inner.getProtocolMessage().getEditedMessage();
                } else {
                    current = inner;
                }
            } else if (current.hasProtocolMessage()
                    && current.getProtocolMessage().hasEditedMessage()) {
                current = current.getProtocolMessage().getEditedMessage();
            } else if (current.hasDeviceSentMessage()
                    && current.getDeviceSentMessage().hasMessage()) {
                current = current.getDeviceSentMessage().getMessage();
            } else {
                break;
            }
        }
        return current;
    }

    /** Parses a message into rich form; non-rich messages yield empty. */
    public static Parsed parse(Wa.Message message) {
        Wa.Message inner = unwrap(message);
        if (inner == null || !inner.hasRichResponseMessage()) {
            return new Parsed(plainText(inner), List.of(), null, null,
                botResponseId(message));
        }
        Wa.AIRichResponseMessage rich = inner.getRichResponseMessage();
        List<String> parts = new ArrayList<>();
        for (Wa.AIRichResponseSubMessage sub : rich.getSubmessagesList()) {
            String part = submessageText(sub);
            if (part != null && !part.isBlank()) parts.add(part);
        }
        byte[] unifiedRaw = rich.hasUnifiedResponse()
            ? rich.getUnifiedResponse().getData().toByteArray() : null;
        String unifiedJson = decodeUnified(unifiedRaw);
        String text = String.join("\n", parts);
        if (text.isBlank() && unifiedJson != null) {
            text = extractUnifiedText(unifiedJson);
        }
        return new Parsed(text.isBlank() ? null : text,
            List.copyOf(rich.getSubmessagesList()), unifiedJson, unifiedRaw,
            botResponseId(message));
    }

    /** Plain text of any message, including rich submessages. */
    public static String plainText(Wa.Message message) {
        Wa.Message inner = unwrap(message);
        if (inner == null) return null;
        if (inner.hasConversation()) return inner.getConversation();
        if (inner.hasExtendedTextMessage() && inner.getExtendedTextMessage().hasText()) {
            return inner.getExtendedTextMessage().getText();
        }
        if (inner.hasRichResponseMessage()) return parse(inner).text();
        return null;
    }

    public static String submessageText(Wa.AIRichResponseSubMessage sub) {
        if (sub.hasMessageText() && !sub.getMessageText().isBlank()) {
            return sub.getMessageText();
        }
        if (sub.hasCodeMetadata()) {
            StringBuilder sb = new StringBuilder();
            var code = sub.getCodeMetadata();
            if (code.hasCodeLanguage() && !code.getCodeLanguage().isBlank()) {
                sb.append("```").append(code.getCodeLanguage()).append('\n');
            } else {
                sb.append("```\n");
            }
            for (var block : code.getCodeBlocksList()) {
                sb.append(block.getCodeContent());
            }
            return sb.append("\n```").toString();
        }
        if (sub.hasTableMetadata()) {
            StringBuilder sb = new StringBuilder();
            var table = sub.getTableMetadata();
            if (table.hasTitle() && !table.getTitle().isBlank()) {
                sb.append(table.getTitle()).append('\n');
            }
            for (var row : table.getRowsList()) {
                sb.append(String.join(" | ", row.getItemsList())).append('\n');
            }
            return sb.toString().strip();
        }
        if (sub.hasLatexMetadata()) {
            StringBuilder sb = new StringBuilder(sub.getLatexMetadata().getText());
            for (var expression : sub.getLatexMetadata().getExpressionsList()) {
                if (!sb.isEmpty()) sb.append(' ');
                sb.append('$').append(expression.getLatexExpression()).append('$');
            }
            return sb.toString().strip();
        }
        if (sub.hasImageMetadata() && sub.getImageMetadata().hasImageText()) {
            return sub.getImageMetadata().getImageText();
        }
        return null;
    }

    static String decodeUnified(byte[] raw) {
        if (raw == null || raw.length == 0) return null;
        String utf8 = new String(raw, StandardCharsets.UTF_8).strip();
        if (looksLikeJson(utf8)) return utf8;
        try {
            String decoded = new String(Base64.getDecoder().decode(utf8),
                StandardCharsets.UTF_8).strip();
            return looksLikeJson(decoded) ? decoded : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean looksLikeJson(String value) {
        return value.startsWith("{") || value.startsWith("[");
    }

    /** Best-effort text pull from unified JSON without a JSON dependency. */
    static String extractUnifiedText(String json) {
        List<String> texts = new ArrayList<>();
        java.util.regex.Matcher matcher = java.util.regex.Pattern
            .compile("\"(?:text|content|markdown)\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
            .matcher(json);
        while (matcher.find()) {
            String value = unescapeJson(matcher.group(1));
            if (!value.isBlank()) texts.add(value);
        }
        return texts.isEmpty() ? null : String.join("\n", texts);
    }

    private static String unescapeJson(String value) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length()) {
                char next = value.charAt(++i);
                switch (next) {
                    case 'n' -> sb.append('\n');
                    case 't' -> sb.append('\t');
                    case 'r' -> sb.append('\r');
                    case 'u' -> {
                        if (i + 4 < value.length()) {
                            sb.append((char) Integer.parseInt(
                                value.substring(i + 1, i + 5), 16));
                            i += 4;
                        }
                    }
                    default -> sb.append(next);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String botResponseId(Wa.Message message) {
        Wa.Message current = message;
        for (int depth = 0; current != null && depth < 4; depth++) {
            if (current.hasMessageContextInfo()
                    && current.getMessageContextInfo().hasBotMetadata()
                    && current.getMessageContextInfo().getBotMetadata()
                        .hasBotResponseId()) {
                return current.getMessageContextInfo().getBotMetadata()
                    .getBotResponseId();
            }
            Wa.Message next = unwrap(current);
            if (next == current) break;
            current = next;
        }
        return null;
    }
}
