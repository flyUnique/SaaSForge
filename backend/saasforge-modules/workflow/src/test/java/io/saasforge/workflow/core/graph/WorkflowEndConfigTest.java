package io.saasforge.workflow.core.graph;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowEndConfigTest {
    @Test
    void malformedModesAndFieldEnumsAreContractErrors() {
        for (Map<String, Object> end : List.<Map<String, Object>>of(Map.of(), Map.of("mode", 1),
                Map.of("mode", "CUSTOM", "fields", List.of(Map.of("name", "value", "source", "CONSTANT", "value", 1))),
                Map.of("mode", "CUSTOM", "fields", List.of(Map.of("name", "value", "source", "CONSTANT", "type", 1, "value", 1))),
                Map.of("mode", "CUSTOM", "fields", List.of(Map.of("name", "value", "type", "NUMBER", "value", 1))))) {
            assertThatThrownBy(() -> WorkflowEndConfig.parse(Map.of("end", end))).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
