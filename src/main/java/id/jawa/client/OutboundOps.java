package id.jawa.client;

import com.google.protobuf.ByteString;
import id.jawa.feature.bot.BotMessages;
import id.jawa.feature.bot.ReportingToken;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.proto.Wa;
import id.jawa.protocol.crypto.Bytes;

final class OutboundOps {

    private final JaWaClient c;

    OutboundOps(JaWaClient c) {
        this.c = c;
    }

    /**
     * Stamps a message secret (and bot persona for {@code @bot} chats) so
     * reporting tokens and bot replies can be derived from it.
     */
    Wa.Message prepareOutbound(String chatJid, Wa.Message msg) {
        Wa.Message prepared = MessageEncoder.ensureMessageSecret(msg);
        boolean botChat = BotMessages.isBotJid(chatJid);
        boolean needsSecret = botChat
            || (c.sendReportingTokens && ReportingToken.eligible(prepared)
                && chatJid != null && !chatJid.endsWith("@newsletter")
                && !"status@broadcast".equals(chatJid));
        boolean hasSecret = prepared.hasMessageContextInfo()
            && prepared.getMessageContextInfo().hasMessageSecret()
            && prepared.getMessageContextInfo().getMessageSecret().size() == 32;
        if (needsSecret && !hasSecret) {
            Wa.MessageContextInfo.Builder context =
                prepared.hasMessageContextInfo()
                    ? prepared.getMessageContextInfo().toBuilder()
                    : Wa.MessageContextInfo.newBuilder();
            context.setMessageSecret(ByteString.copyFrom(Bytes.random(32)));
            prepared = prepared.toBuilder().setMessageContextInfo(context).build();
            hasSecret = true;
        }
        if (botChat && (!prepared.hasMessageContextInfo()
                || !prepared.getMessageContextInfo().hasBotMetadata()
                || !prepared.getMessageContextInfo().getBotMetadata()
                    .hasPersonaId())) {
            byte[] secret = hasSecret ? prepared.getMessageContextInfo()
                .getMessageSecret().toByteArray() : Bytes.random(32);
            prepared = BotMessages.withBotContext(prepared,
                BotMessages.META_AI_PERSONA, secret, null);
        }
        return prepared;
    }

    static String cleanInviteCode(String code) {
        if (code == null) return "";
        String s = code.trim();
        if (s.startsWith("https://chat.whatsapp.com/")) {
            return s.substring("https://chat.whatsapp.com/".length());
        }
        if (s.startsWith("http://chat.whatsapp.com/")) {
            return s.substring("http://chat.whatsapp.com/".length());
        }
        if (s.startsWith("chat.whatsapp.com/")) {
            return s.substring("chat.whatsapp.com/".length());
        }
        return s;
    }

    static byte[] encodeUintBE(int value, int width) {
        byte[] out = new byte[width];
        for (int i = 0; i < width; i++) out[width - 1 - i] = (byte) ((value >>> (8 * i)) & 0xFF);
        return out;
    }

    static String extractJsonField(String json, String fieldName) {
        if (json == null) return null;
        String needle = "\"" + fieldName + "\"";
        int idx = json.indexOf(needle);
        if (idx < 0) return null;
        int colon = json.indexOf(':', idx + needle.length());
        if (colon < 0) return null;
        int start = colon + 1;
        while (start < json.length() && Character.isWhitespace(json.charAt(start))) start++;
        if (start >= json.length()) return null;
        if (json.charAt(start) == '"') {
            int end = json.indexOf('"', start + 1);
            return end > start ? json.substring(start + 1, end) : null;
        }
        int end = start;
        while (end < json.length() && json.charAt(end) != ',' && json.charAt(end) != '}' && json.charAt(end) != ']') end++;
        return json.substring(start, end).trim();
    }

    static String extractNestedJsonField(String json, String parentField, String childField) {
        if (json == null) return null;
        String needle = "\"" + parentField + "\"";
        int idx = json.indexOf(needle);
        if (idx < 0) return null;
        int brace = json.indexOf('{', idx + needle.length());
        if (brace < 0 || brace > idx + needle.length() + 10) return null;
        int closeBrace = json.indexOf('}', brace);
        if (closeBrace < 0) return null;
        String block = json.substring(brace, closeBrace + 1);
        return extractJsonField(block, childField);
    }
}
