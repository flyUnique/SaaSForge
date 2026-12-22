package io.saasforge.common.json;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonValuesTest {
    @Test void normalizesJsonTreesToTheSameImmutableValuesWithoutSharingMutableNodes() {
        var tree = tools.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        tree.putArray("values").add(new BigInteger("90071992547409930")).addNull();
        var snapshot = JsonValues.immutableJsonMap(Map.of("tree", tree), "configuration");
        tree.withArray("values").removeAll();
        assertThat(((Map<?, ?>) snapshot.get("tree")).get("values"))
                .isEqualTo(java.util.Arrays.asList(new BigInteger("90071992547409930"), null));
        assertThatThrownBy(() -> ((List<?>) ((Map<?, ?>) snapshot.get("tree")).get("values")).clear())
                .isInstanceOf(UnsupportedOperationException.class);
        var cycle = tools.jackson.databind.node.JsonNodeFactory.instance.objectNode(); cycle.set("self", cycle);
        assertThatThrownBy(() -> JsonValues.immutableJsonMap(Map.of("tree", cycle), "configuration")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JsonValues.immutableJsonMap(Map.of("tree", new tools.jackson.databind.node.POJONode(new Object())), "configuration"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JsonValues.immutableJsonMap(Map.of("tree", tools.jackson.databind.node.BinaryNode.valueOf(new byte[]{1})), "configuration"))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void snapshotsNestedJsonAndRetainsExactNumbersAndNullableValues() {
        var list = new ArrayList<Object>(); list.add(new BigInteger("90071992547409930")); list.add(null);
        var child = new LinkedHashMap<String, Object>(); child.put("values", list);
        var snapshot = JsonValues.immutableJsonMap(Map.of("nested", child), "configuration");
        list.clear(); child.clear();
        assertThat(((Map<?, ?>) snapshot.get("nested")).get("values")).isEqualTo(java.util.Arrays.asList(new BigInteger("90071992547409930"), null));
        assertThatThrownBy(() -> ((Map<?, ?>) snapshot.get("nested")).clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> ((List<?>) ((Map<?, ?>) snapshot.get("nested")).get("values")).clear()).isInstanceOf(UnsupportedOperationException.class);
    }
    @Test void rejectsCyclesUnsupportedValuesNonFiniteNumbersAndInvalidUnicode() {
        var cycle = new LinkedHashMap<String, Object>(); cycle.put("cycle", cycle);
        assertThatThrownBy(() -> JsonValues.immutableJsonMap(cycle, "configuration")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JsonValues.immutableJsonMap(Map.of("object", new Object()), "configuration")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JsonValues.immutableJsonMap(Map.of("number", Double.NaN), "configuration")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JsonValues.immutableJsonMap(Map.of("text", "\uD800"), "configuration")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> JsonValues.immutableJsonMap(Map.of(1, "wrong key"), "configuration")).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsExcessiveDepthAndAllowsSharedAcyclicValues() {
        var child = Map.of("value", "same");
        assertThat(JsonValues.immutableJsonMap(Map.of("one", child, "two", child), "configuration")).containsKeys("one", "two");
        Map<String, Object> deep = Map.of();
        for (int i = 0; i < 70; i++) deep = Map.of("child", deep);
        var input = deep;
        assertThatThrownBy(() -> JsonValues.immutableJsonMap(input, "configuration")).isInstanceOf(IllegalArgumentException.class);
    }
}
