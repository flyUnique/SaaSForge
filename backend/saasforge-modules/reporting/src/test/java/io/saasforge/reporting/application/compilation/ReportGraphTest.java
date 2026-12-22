package io.saasforge.reporting.application.compilation;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ReportGraphTest {

    @Test
    void orders_independent_nodes_in_the_same_stable_layer() {
        ReportGraph graph = new ReportGraph(Map.of(
                "formula:z", java.util.Set.of("dataset:b"),
                "dataset:b", java.util.Set.of(),
                "dataset:a", java.util.Set.of()));

        assertThat(graph.topologicalLayers()).containsExactly(
                java.util.List.of("dataset:a", "dataset:b"), java.util.List.of("formula:z"));
    }

    @Test
    void returns_the_exact_cycle_path() {
        ReportGraph graph = new ReportGraph(Map.of(
                "cell:a", java.util.Set.of("cell:b"), "cell:b", java.util.Set.of("cell:c"),
                "cell:c", java.util.Set.of("cell:a")));

        assertThat(graph.cycle()).containsExactly("cell:a", "cell:b", "cell:c", "cell:a");
    }
}
