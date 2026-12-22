package io.saasforge.fileparsing.core.quality;

import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContentFailureStrategyConfigurationTest {
    private final JsonMapper mapper = new JsonMapper();

    @Test
    void freezesExplicitPolicyIntoChildAndLeavesOrdinaryPlanShapeUnchanged() {
        var entries = List.of(withPolicy(List.of("FIELD_MISSING", "AMBIGUOUS_LAYOUT")), normal("second"));
        var parameters = Map.<String, Object>of("strategies", entries);
        var policies = ExtractionStrategyConfiguration.parse(parameters, mapper);
        assertThat(policies.getFirst().onContentFailure()).containsExactlyInAnyOrder(
                FileParseContentFailureReason.FIELD_MISSING, FileParseContentFailureReason.AMBIGUOUS_LAYOUT);
        var root = root(parameters);
        var child = ExtractionStrategyConfiguration.childPlan(root, policies.getFirst(), mapper);
        assertThat(child.parameters().get("onContentFailure")).isEqualTo(List.of("FIELD_MISSING", "AMBIGUOUS_LAYOUT"));
        var ordinary = ExtractionStrategyConfiguration.childPlan(root, policies.getLast(), mapper);
        assertThat(ordinary.parameters()).doesNotContainKey("onContentFailure");
        assertThat(ordinary.parameters()).containsOnlyKeys("parentUnitCode", "strategyCode", "delegate", "quality");
    }

    @Test
    void rejectsLastEmptyDuplicateUnknownOrUntypedPolicy() {
        assertThatThrownBy(() -> ExtractionStrategyConfiguration.parse(Map.of("strategies", List.of(withPolicy(List.of("FIELD_MISSING")))), mapper))
                .isInstanceOf(IllegalArgumentException.class);
        for (Object policy : List.of(List.of(), List.of("FIELD_MISSING", "FIELD_MISSING"), List.of("PROVIDER_TIMEOUT"), "FIELD_MISSING",
                List.of("FIELD_MISSING", "AMBIGUOUS_LAYOUT", "UNKNOWN"))) {
            assertThatThrownBy(() -> ExtractionStrategyConfiguration.parse(
                    Map.of("strategies", List.of(withPolicy(policy), normal("second"))), mapper)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static Map<String, Object> withPolicy(Object policy) {
        var result = new LinkedHashMap<>(normal("first"));
        result.put("onContentFailure", policy);
        return result;
    }
    private static Map<String, Object> normal(String code) {
        return Map.of("code", code, "processorCode", "extract-" + code, "processorVersion", "1",
                "parameters", Map.of(), "quality", Map.of("requiredPaths", List.of("/fields/value")));
    }
    private static FileParseUnitPlan root(Map<String, Object> parameters) {
        return new FileParseUnitPlan("root", 21L, List.of(101L), 31L, "handler", "document.strategy-extract", "1",
                parameters, "a".repeat(64), null, FileParseUnitKind.ROOT, null);
    }
}
