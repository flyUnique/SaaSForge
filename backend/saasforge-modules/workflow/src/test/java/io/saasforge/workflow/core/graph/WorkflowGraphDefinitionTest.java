package io.saasforge.workflow.core.graph;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowGraphDefinitionTest {

    @Test
    void copiesGraphEdgesAndRejectsNullCollections() {
        WorkflowGraphEdge edge = new WorkflowGraphEdge(
                "start_to_form",
                "start",
                "ok",
                "profile_form",
                Map.of("companyName", "$.input.companyName")
        );

        WorkflowGraphDefinition definition = new WorkflowGraphDefinition(
                List.of(edge),
                Map.of("maxNodes", 20),
                Map.of("start", Map.of("x", 10, "y", 20))
        );

        assertThat(definition.edges()).containsExactly(edge);
        assertThatThrownBy(() -> new WorkflowGraphDefinition(null, Map.of(), Map.of()))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("edges");
    }
}
