package id.jawa.feature.abprops;

import id.jawa.protocol.codec.BinaryNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AbPropsTest {

    @Test
    void buildsQueryWithHashAndRefreshId() {
        BinaryNode iq = AbProps.buildQuery("iq1", "hash1", "7");
        assertThat(iq.attr("xmlns")).isEqualTo("abt");
        assertThat(iq.attr("type")).isEqualTo("get");
        BinaryNode props = iq.child("props");
        assertThat(props.attr("protocol")).isEqualTo("1");
        assertThat(props.attr("hash")).isEqualTo("hash1");
        assertThat(props.attr("refresh_id")).isEqualTo("7");
    }

    @Test
    void parsesAndAppliesFullThenDelta() {
        AbProps.Cache cache = new AbProps.Cache();
        AbProps.Snapshot full = AbProps.parseResponse(response(false,
            prop(10518, "true"), prop(9666, "false"), prop(42, "17")));
        AbProps.Snapshot applied = cache.apply(full);
        assertThat(applied.hash()).isEqualTo("hash1");
        assertThat(applied.bool(10518, false)).isTrue();
        assertThat(applied.bool(9666, true)).isFalse();
        assertThat(applied.integer(42, 0)).isEqualTo(17);

        AbProps.Snapshot delta = AbProps.parseResponse(response(true,
            prop(9666, "true")));
        AbProps.Snapshot merged = cache.apply(delta);
        assertThat(merged.bool(10518, false)).isTrue();
        assertThat(merged.bool(9666, false)).isTrue();
        assertThat(merged.integer(42, 0)).isEqualTo(17);
    }

    @Test
    void deltaAgainstEmptyCacheSeeds() {
        AbProps.Cache cache = new AbProps.Cache();
        cache.apply(AbProps.parseResponse(response(true, prop(1, "x"))));
        assertThat(cache.value(1)).isEqualTo("x");
        assertThat(cache.seeded()).isTrue();
    }

    private static BinaryNode prop(int code, String value) {
        return new BinaryNode("prop",
            Map.of("config_code", Integer.toString(code), "config_value", value), null);
    }

    private static BinaryNode response(boolean delta, BinaryNode... props) {
        Map<String, String> attrs = delta
            ? Map.of("hash", "hash2", "delta", "true", "refresh", "3600")
            : Map.of("hash", "hash1", "ab_key", "key1", "refresh_id", "7");
        return new BinaryNode("iq", Map.of("type", "result"),
            List.of(new BinaryNode("props", attrs, List.of(props))));
    }
}
