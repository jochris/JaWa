package id.jawa.feature.username;

import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UsernamesTest {

    @Test
    void validationRules() {
        assertEquals("jane.doe", Usernames.requireValid("@jane.doe"));
        assertEquals("INVALID_LENGTH", Usernames.validate("ab"));
        assertEquals("INVALID_CHARACTER", Usernames.validate("jane-doe"));
        assertEquals("INVALID_NO_LETTERS", Usernames.validate("12345"));
        assertEquals("INVALID_PERIODS", Usernames.validate(".jane"));
        assertEquals("INVALID_PERIODS", Usernames.validate("ja..ne"));
        assertEquals("INVALID_WWW_PREFIX", Usernames.validate("www.jane"));
        assertEquals("INVALID_DOMAIN_SUFFIX", Usernames.validate("jane.com"));
        assertEquals("INVALID_WORD", Usernames.validate("my.whatsapp"));
        assertNull(Usernames.validate("jane_doe.1"));
    }

    @Test
    void keyValidation() {
        assertTrue(Usernames.isValidKey("4821"));
        assertTrue(Usernames.isValidKey("A1B2C3"));
        assertFalse(Usernames.isValidKey("482"));
        assertFalse(Usernames.isValidKey("a1b2c3"));
    }

    @Test
    void parseInfoAndAvailability() {
        Usernames.Info info = Usernames.parseInfo(
            "{\"data\":{\"xwa2_username_get\":{\"username_info\":"
                + "{\"username\":\"@jane.doe\",\"state\":\"ACTIVE\","
                + "\"pin\":\"4821\"}}}}");
        assertEquals("jane.doe", info.username());
        assertEquals("ACTIVE", info.state());
        assertEquals("4821", info.key());

        Usernames.Info empty = Usernames.parseInfo(
            "{\"data\":{\"xwa2_username_get\":{\"username_info\":null}}}");
        assertNull(empty.username());
        assertNull(empty.state());

        Usernames.Availability availability = Usernames.parseAvailability(
            "{\"data\":{\"xwa2_username_check\":{\"result\":\"FAIL\","
                + "\"suggestions\":[\"jane.doe1\",\"@jane.doe2\"]}}}");
        assertFalse(availability.available());
        assertEquals(List.of("jane.doe1", "jane.doe2"),
            availability.suggestions());
        assertTrue(Usernames.parseSuccess(
            "{\"data\":{\"xwa2_username_set\":{\"result\":\"SUCCESS\"}}}",
            "xwa2_username_set"));
    }

    @Test
    void usyncFetchParse() {
        BinaryNode query = Usernames.buildFetchQuery("iq1", "sid1",
            List.of("111@lid", "222@lid"));
        BinaryNode usync = query.child("usync");
        assertEquals("username",
            usync.child("query").childrenList().get(0).tag());
        assertEquals(2, usync.child("list").children("user").size());

        BinaryNode result = new BinaryNode("iq", Map.of("type", "result"),
            List.of(new BinaryNode("usync", Map.of(), List.of(
                new BinaryNode("list", Map.of(), List.of(
                    new BinaryNode("user", Map.of("jid", "111@lid"),
                        List.of(new BinaryNode("username", Map.of(),
                            "jane.doe"))),
                    new BinaryNode("user", Map.of("jid", "222@lid"),
                        List.of(new BinaryNode("username", Map.of(), "")))
                ))))));
        Map<String, String> usernames = Usernames.parseFetchResult(result);
        assertEquals("jane.doe", usernames.get("111@lid"));
        assertTrue(usernames.containsKey("222@lid"));
        assertNull(usernames.get("222@lid"));
    }

    @Test
    void usyncResolveParse() {
        BinaryNode query = Usernames.buildResolveQuery("iq1", "sid1",
            "jane.doe", "4821");
        BinaryNode contact = query.child("usync").child("list")
            .children("user").get(0).child("contact");
        assertEquals("jane.doe", contact.attr("username"));
        assertEquals("4821", contact.attr("pin"));

        BinaryNode found = resolveResult("111:3@lid", "in", "jane.doe");
        Usernames.Resolved resolved =
            Usernames.parseResolveResult(found, "jane.doe");
        assertEquals("111@lid", resolved.lid());
        assertFalse(resolved.keyRequired());

        Usernames.Resolved keyRequired = Usernames.parseResolveResult(
            resolveResult(null, "in", "jane.doe"), "jane.doe");
        assertTrue(keyRequired.keyRequired());
        assertNull(keyRequired.lid());

        assertNull(Usernames.parseResolveResult(
            resolveResult("111@lid", "out", null), "jane.doe"));
    }

    private static BinaryNode resolveResult(String jid, String type,
                                            String username) {
        Map<String, String> contactAttrs = username == null
            ? Map.of("type", type)
            : Map.of("type", type, "username", username);
        Map<String, String> userAttrs = jid == null ? Map.of()
            : Map.of("jid", jid);
        return new BinaryNode("iq", Map.of("type", "result"),
            List.of(new BinaryNode("usync", Map.of(), List.of(
                new BinaryNode("list", Map.of(), List.of(
                    new BinaryNode("user", userAttrs,
                        List.of(new BinaryNode("contact", contactAttrs, null)))
                ))))));
    }
}
