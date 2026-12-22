package io.saasforge.metadatarelease.core.application;

import io.saasforge.common.json.JsonContractSupport;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RuntimeImpactTest {
    @Test void allTypedValuesRoundTripWithClosedStringMillisecondsAndEmptySentinels() throws Exception {
        var mapper = JsonContractSupport.strictMapper();
        var value = RuntimeImpact.known(RuntimeImpact.enabled(null, false),
                new RuntimeImpact.Effect(RuntimeImpact.Field.DEFAULT_NAVIGATION, new RuntimeImpact.UnavailableValue(), new RuntimeImpact.BooleanValue(true)),
                new RuntimeImpact.Effect(RuntimeImpact.Field.AGENT_ALIASES, new RuntimeImpact.UnavailableValue(), new RuntimeImpact.UnchangedValue()),
                new RuntimeImpact.Effect(RuntimeImpact.Field.CACHE_MODE, new RuntimeImpact.TextValue("OFF"), new RuntimeImpact.TextValue("LOCAL")),
                new RuntimeImpact.Effect(RuntimeImpact.Field.CACHE_LOCAL_TTL_MILLIS,
                        new RuntimeImpact.MillisecondsValue("0"), new RuntimeImpact.MillisecondsValue(Long.toString(Long.MAX_VALUE))));
        var tree = mapper.readTree(mapper.writeValueAsString(value));
        assertThat(tree.path("effects").get(0).path("before").size()).isEqualTo(1);
        assertThat(tree.path("effects").get(0).path("before").path("kind").asText()).isEqualTo("ABSENT");
        assertThat(tree.path("effects").get(2).path("proposed").size()).isEqualTo(1);
        assertThat(tree.path("effects").get(2).path("proposed").path("kind").asText()).isEqualTo("UNCHANGED");
        assertThat(tree.path("effects").get(4).path("proposed").path("value").isTextual()).isTrue();
        assertThat(mapper.readValue(mapper.writeValueAsString(value), RuntimeImpact.class)).isEqualTo(value);
        assertThat(mapper.readValue(mapper.writeValueAsString(RuntimeImpact.notApplicable()), RuntimeImpact.class)).isEqualTo(RuntimeImpact.notApplicable());
    }
    @Test void statusesAndDuplicateEffectsCannotInventKnownOrNoImpactFacts() {
        assertThatThrownBy(() -> new RuntimeImpact(RuntimeImpact.Status.KNOWN, List.of())).hasMessageContaining("RUNTIME_IMPACT_INVALID");
        var effect = RuntimeImpact.enabled(false, true);
        assertThatThrownBy(() -> new RuntimeImpact(RuntimeImpact.Status.NOT_APPLICABLE, List.of(effect))).hasMessageContaining("RUNTIME_IMPACT_INVALID");
        assertThatThrownBy(() -> RuntimeImpact.known(effect, effect)).hasMessageContaining("RUNTIME_IMPACT_INVALID");
    }
    @Test void fieldSpecificValuesRejectWrongTypesAndFabricatedAliases() {
        assertThatThrownBy(() -> new RuntimeImpact.Effect(RuntimeImpact.Field.ENABLED, new RuntimeImpact.TextValue("false"), new RuntimeImpact.BooleanValue(true)))
                .hasMessageContaining("RUNTIME_IMPACT_INVALID");
        assertThatThrownBy(() -> new RuntimeImpact.Effect(RuntimeImpact.Field.AGENT_ALIASES, new RuntimeImpact.TextValue("prod"), new RuntimeImpact.UnchangedValue()))
                .hasMessageContaining("RUNTIME_IMPACT_INVALID");
        assertThatThrownBy(() -> new RuntimeImpact.Effect(RuntimeImpact.Field.ACTIVE_INITIALIZATION_TEMPLATE, new RuntimeImpact.AbsentValue(), new RuntimeImpact.TextValue("a".repeat(121))))
                .hasMessageContaining("RUNTIME_IMPACT_INVALID");
    }
    @Test void canonicalMillisecondsAndUnknownPropertiesAreRejected() {
        for (String value : List.of("-1", "01", "1.0", "9223372036854775808"))
            assertThatThrownBy(() -> new RuntimeImpact.MillisecondsValue(value)).hasMessageContaining("RUNTIME_IMPACT_INVALID");
        var mapper = JsonContractSupport.strictMapper();
        assertThatThrownBy(() -> mapper.readValue("{\"status\":\"UNAVAILABLE\",\"effects\":[],\"enabled\":true}", RuntimeImpact.class)).isInstanceOf(Exception.class);
        assertThatThrownBy(() -> mapper.readValue("{\"status\":\"KNOWN\",\"effects\":[{\"field\":\"ENABLED\",\"before\":{\"kind\":\"ABSENT\",\"value\":false},\"proposed\":{\"kind\":\"BOOLEAN\",\"value\":true}}]}", RuntimeImpact.class)).isInstanceOf(Exception.class);
    }
}
