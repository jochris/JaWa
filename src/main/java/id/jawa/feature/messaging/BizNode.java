package id.jawa.feature.messaging;

import id.jawa.protocol.codec.BinaryNode;
import id.jawa.proto.Wa;

import java.util.List;
import java.util.Map;

/**
 * The {@code <biz>} stanza node WhatsApp expects next to interactive
 * messages, matching current WhatsApp Web (Baileys 7.2.x
 * {@code getBizNodeForMessage}):
 *
 * <ul>
 *   <li>Payment checkout flows carry {@code native_flow_name} on the biz
 *       node itself: {@code review_and_pay} renders as
 *       {@code order_details}, {@code payment_info} as
 *       {@code payment_info}.</li>
 *   <li>Lists get {@code <biz><list type="single_select|product_list"
 *       v="2"/></biz>} following the proto list type.</li>
 *   <li>Every other native-flow message (buttons, carousel, catalog,
 *       template) gets {@code <interactive type="native_flow" v="1">
 *       <native_flow v="9" name="mixed"/></interactive>}; WhatsApp Web
 *       accepts {@code mixed} for any button set and checks each flow from
 *       the buttons themselves.</li>
 * </ul>
 *
 * <p>Hosting attributes ({@code actual_actors}, {@code host_storage},
 * {@code privacy_mode_ts}) and {@code <quality_control>} are deliberately
 * not sent: WhatsApp Web only adds hosting attributes for Meta-hosted
 * businesses, and recipients treat a sender that sets them as one.</p>
 */
public final class BizNode {

    private BizNode() {}

    public static BinaryNode buildIfNeeded(Wa.Message message) {
        if (message == null) return null;
        if (message.hasViewOnceMessage() && message.getViewOnceMessage().hasMessage()) {
            message = message.getViewOnceMessage().getMessage();
        }
        boolean isButtons     = message.hasButtonsMessage();
        boolean isList        = message.hasListMessage();
        boolean isInteractive = message.hasInteractiveMessage();
        boolean isTemplate    = message.hasTemplateMessage();
        if (!isButtons && !isList && !isInteractive && !isTemplate) return null;

        String paymentFlow = paymentFlowName(message);
        if (paymentFlow != null) {
            return new BinaryNode("biz",
                Map.of("native_flow_name", paymentFlow), List.of());
        }
        if (isList) {
            String type = message.getListMessage().getListType()
                    == Wa.Message.ListMessage.ListType.PRODUCT_LIST
                ? "product_list" : "single_select";
            return new BinaryNode("biz", Map.of(), List.of(
                new BinaryNode("list", Map.of("v", "2", "type", type), null)));
        }
        return new BinaryNode("biz", Map.of(), List.of(
            new BinaryNode("interactive",
                Map.of("type", "native_flow", "v", "1"),
                List.of(new BinaryNode("native_flow",
                    Map.of("v", "9", "name", "mixed"), null)))));
    }

    /**
     * The biz {@code native_flow_name} for payment checkout buttons, or
     * null for ordinary interactive messages.
     */
    static String paymentFlowName(Wa.Message message) {
        if (!message.hasInteractiveMessage()) return null;
        var interactive = message.getInteractiveMessage();
        if (!interactive.hasNativeFlowMessage()) return null;
        for (var button : interactive.getNativeFlowMessage().getButtonsList()) {
            switch (button.getName()) {
                case "review_and_pay" -> { return "order_details"; }
                case "payment_info" -> { return "payment_info"; }
                default -> { }
            }
        }
        return null;
    }
}
