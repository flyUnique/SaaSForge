package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowJoinConfigTest {
    @Test
    void rejectsGraphAliasesAndStringCounts() {
        assertThatThrownBy(() -> resolve(Map.of("join_mode", "ANY")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resolve(Map.of("joinMode", "N_OF", "required_arrivals", 2)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resolve(Map.of("joinMode", "N_OF", "requiredArrivals", "2")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resolvesCanonicalModesAndChecksThreshold() {
        assertThat(resolve(Map.of()).requiredArrivals()).isEqualTo(3);
        assertThat(resolve(Map.of("joinMode", "ANY")).requiredArrivals()).isEqualTo(1);
        assertThat(resolve(Map.of("joinMode", "N_OF", "requiredArrivals", 2)).requiredArrivals()).isEqualTo(2);
        assertThatThrownBy(() -> resolve(Map.of("joinMode", "N_OF", "requiredArrivals", 4)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> resolve(Map.of("joinMode", "N_OF", "requiredArrivals", -4294967295L)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private WorkflowJoinConfig.Settings resolve(Map<String, Object> config) {
        return WorkflowJoinConfig.resolve(new WorkflowNodeTemplate("join", "join", WorkflowNodeType.JOIN,
                WorkflowOwnerType.PLATFORM, "join", 10, true, Map.of(), Map.of(), config, Map.of()), 3);
    }
}
