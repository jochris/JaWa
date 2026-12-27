package id.jawa.feature.business;

import id.jawa.domain.model.BusinessProfile;
import id.jawa.domain.model.Jid;
import id.jawa.protocol.codec.BinaryNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builders for WhatsApp Business {@code w:biz} IQ stanzas.
 * <p>
 * The edit shape follows zapo's {@code buildEditBusinessProfileIq}: a
 * {@code set} IQ in {@code w:biz} carrying
 * {@code <business_profile v="3" mutation_type="delta">} with one child per
 * changed field. Null fields are left untouched; an empty website list
 * clears websites (empty {@code <website/>} node); at most two websites.
 * Business-hours open/close times are minutes from midnight and only apply
 * to {@code specific_hours}; closed days are omitted, not a mode.
 */
public final class BusinessStanzas {

    private static final Set<String> HOURS_MODES =
        Set.of("open_24h", "specific_hours", "appointment_only");
    private static final Set<String> HOURS_DAYS =
        Set.of("sun", "mon", "tue", "wed", "thu", "fri", "sat");

    private BusinessStanzas() {}

    /**
     * Editable own-business-profile fields. Every component is nullable:
     * null leaves the field untouched on the server.
     *
     * @param address Physical address
     * @param description Business description
     * @param email Contact email
     * @param websites Up to two website URLs; empty list clears them
     * @param categoryIds Industry category ids
     * @param businessHoursTimeZone Timezone for {@code businessHours}
     * @param businessHours Open days only; closed days omitted
     * @param latitude Latitude, if set
     * @param longitude Longitude, if set
     */
    public record EditProfile(
        String address,
        String description,
        String email,
        List<String> websites,
        List<String> categoryIds,
        String businessHoursTimeZone,
        List<BusinessProfile.BusinessHourConfig> businessHours,
        Double latitude,
        Double longitude
    ) {
        public static Builder builder() { return new Builder(); }

        public static final class Builder {
            private String address;
            private String description;
            private String email;
            private List<String> websites;
            private List<String> categoryIds;
            private String businessHoursTimeZone;
            private List<BusinessProfile.BusinessHourConfig> businessHours;
            private Double latitude;
            private Double longitude;

            public Builder address(String v) { address = v; return this; }
            public Builder description(String v) { description = v; return this; }
            public Builder email(String v) { email = v; return this; }
            public Builder websites(List<String> v) { websites = v; return this; }
            public Builder categoryIds(List<String> v) { categoryIds = v; return this; }
            public Builder businessHours(String timezone,
                                         List<BusinessProfile.BusinessHourConfig> v) {
                businessHoursTimeZone = timezone;
                businessHours = v;
                return this;
            }
            public Builder latitude(Double v) { latitude = v; return this; }
            public Builder longitude(Double v) { longitude = v; return this; }

            public EditProfile build() {
                return new EditProfile(address, description, email, websites,
                    categoryIds, businessHoursTimeZone, businessHours, latitude, longitude);
            }
        }
    }

    /** Builds the delta edit-profile IQ (without the transport id filled by caller if empty). */
    public static BinaryNode editBusinessProfileIq(String iqId, EditProfile edit) {
        if (edit == null) throw new IllegalArgumentException("edit profile is required");
        List<BinaryNode> children = new ArrayList<>();
        if (edit.address() != null) children.add(text("address", edit.address()));
        if (edit.description() != null) children.add(text("description", edit.description()));
        if (edit.email() != null) children.add(text("email", edit.email()));
        if (edit.latitude() != null) children.add(text("latitude", String.valueOf(edit.latitude())));
        if (edit.longitude() != null) children.add(text("longitude", String.valueOf(edit.longitude())));
        if (edit.websites() != null) {
            if (edit.websites().size() > 2) {
                throw new IllegalArgumentException("business profile supports at most 2 websites");
            }
            if (edit.websites().isEmpty()) {
                children.add(BinaryNode.of("website"));
            } else {
                for (String url : edit.websites()) children.add(text("website", url));
            }
        }
        if (edit.categoryIds() != null) {
            List<BinaryNode> cats = new ArrayList<>();
            for (String id : edit.categoryIds()) {
                cats.add(new BinaryNode("category", Map.of("id", id), null));
            }
            children.add(new BinaryNode("categories", Map.of(), cats));
        }
        if (edit.businessHours() != null) {
            children.add(businessHoursNode(edit.businessHoursTimeZone(), edit.businessHours()));
        }
        if (children.isEmpty()) {
            throw new IllegalArgumentException("edit profile has no fields to change");
        }
        BinaryNode profile = new BinaryNode("business_profile",
            Map.of("v", "3", "mutation_type", "delta"), children);
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", Jid.SERVER_WHATSAPP);
        attrs.put("type", "set");
        attrs.put("xmlns", "w:biz");
        if (iqId != null && !iqId.isBlank()) attrs.put("id", iqId);
        return new BinaryNode("iq", attrs, List.of(profile));
    }


    public record CoverPhotoUpload(String id, String token, String timestamp) {
        public CoverPhotoUpload {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("cover photo id is required");
            }
            if (token == null || token.isBlank()) {
                throw new IllegalArgumentException("cover photo token is required");
            }
            if (timestamp == null || timestamp.isBlank()) {
                throw new IllegalArgumentException("cover photo timestamp is required");
            }
        }
    }

    public static BinaryNode coverPhotoIq(String iqId, CoverPhotoUpload upload) {
        if (upload == null) {
            throw new IllegalArgumentException("cover photo upload is required");
        }
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("id", upload.id());
        attrs.put("op", "update");
        attrs.put("token", upload.token());
        attrs.put("ts", upload.timestamp());
        return coverPhotoIq(iqId, attrs);
    }

    public static BinaryNode removeCoverPhotoIq(String iqId, String coverPhotoId) {
        if (coverPhotoId == null || coverPhotoId.isBlank()) {
            throw new IllegalArgumentException("cover photo id is required");
        }
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("op", "delete");
        attrs.put("id", coverPhotoId);
        return coverPhotoIq(iqId, attrs);
    }

    private static BinaryNode coverPhotoIq(String iqId, Map<String, String> coverAttrs) {
        BinaryNode cover = new BinaryNode("cover_photo", coverAttrs, null);
        BinaryNode profile = new BinaryNode("business_profile",
            Map.of("v", "3", "mutation_type", "delta"), List.of(cover));
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", Jid.SERVER_WHATSAPP);
        attrs.put("type", "set");
        attrs.put("xmlns", "w:biz");
        if (iqId != null && !iqId.isBlank()) attrs.put("id", iqId);
        return new BinaryNode("iq", attrs, List.of(profile));
    }

    public static String coverPhotoId(BinaryNode profile) {
        if (profile == null) return null;
        BinaryNode cover = profile.child("cover_photo");
        if (cover != null) {
            if (cover.attr("id") != null && !cover.attr("id").isBlank()) {
                return cover.attr("id");
            }
            if (cover.textContent() != null && !cover.textContent().isBlank()) {
                return cover.textContent();
            }
        }
        BinaryNode options = profile.child("profile_options");
        if (options != null) {
            BinaryNode option = options.child("cover_photo");
            if (option != null && option.textContent() != null
                    && !option.textContent().isBlank()) {
                return option.textContent();
            }
        }
        return null;
    }

    static BinaryNode businessHoursNode(String timezone,
                                        List<BusinessProfile.BusinessHourConfig> hours) {
        List<BinaryNode> configs = new ArrayList<>();
        for (BusinessProfile.BusinessHourConfig h : hours) {
            if (h.dayOfWeek() == null || !HOURS_DAYS.contains(h.dayOfWeek())) {
                throw new IllegalArgumentException(
                    "invalid business hours day '" + h.dayOfWeek() + "' (expected sun..sat)");
            }
            if (h.mode() == null || !HOURS_MODES.contains(h.mode())) {
                throw new IllegalArgumentException(
                    "invalid business hours mode '" + h.mode()
                        + "' (expected open_24h, specific_hours, appointment_only;"
                        + " closed days must be omitted)");
            }
            Map<String, String> attrs = new LinkedHashMap<>();
            attrs.put("day_of_week", h.dayOfWeek());
            attrs.put("mode", h.mode());
            if ("specific_hours".equals(h.mode())) {
                if (h.openTime() != null) attrs.put("open_time", h.openTime());
                if (h.closeTime() != null) attrs.put("close_time", h.closeTime());
            }
            configs.add(new BinaryNode("business_hours_config", attrs, null));
        }
        Map<String, String> attrs = timezone == null || timezone.isBlank()
            ? Map.of() : Map.of("timezone", timezone);
        return new BinaryNode("business_hours", attrs, configs);
    }

    private static BinaryNode text(String tag, String value) {
        return new BinaryNode(tag, Map.of(), value);
    }
}
