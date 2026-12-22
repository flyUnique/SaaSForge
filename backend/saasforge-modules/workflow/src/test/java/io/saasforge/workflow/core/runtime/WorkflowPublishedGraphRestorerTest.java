package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.condition.CompiledWorkflowCondition;
import io.saasforge.workflow.core.graph.WorkflowCompiledWire;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.CODEC;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.HASHER;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.compiled;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.edge;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.edges;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.legacy;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.list;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.map;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.nativeTemplate;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.node;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.nodes;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseFixtures.template;
import static io.saasforge.workflow.core.runtime.WorkflowPublishedReleaseLoaderTest.releaseInvalid;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;

class WorkflowPublishedGraphRestorerTest {
    private final WorkflowGraphCompiler topology = spy(new WorkflowGraphCompiler());
    private final WorkflowPublishedReleaseLoader loader = new WorkflowPublishedReleaseLoader(mock(WorkflowTemplateRepository.class),
                CODEC,
                HASHER);

    static Stream<Consumer<Map<String, Object>>> tupleChanges() {
        return Stream.of(raw -> list(map(raw.get("graph")).get("edges")).get(1).put("sourcePort", "other"),
                raw -> list(map(raw.get("graph")).get("edges")).get(0).put("sourceNodeKey", "start"),
                raw -> list(map(raw.get("graph")).get("edges")).get(0).put("targetNodeKey", "gate"),
                raw -> {
                    list(map(raw.get("graph")).get("edges")).get(0).put("edgeKey", "aa");
                    var mappings = map(raw.get("edgeInputMappings"));
                    mappings.put("aa", mappings.remove("a"));
                });
    }

    @ParameterizedTest
    @MethodSource("tupleChanges")
    void internallyValidWireCannotReplaceAnyAuthorEdgeTupleField(Consumer<Map<String, Object>> mutation) {
        var authorEdges = new ArrayList<>(nativeTemplate(1).graphDefinition().edges());
        authorEdges.add(edge("b", "start", "alternate", "end"));
        var t = compiled(edges(nativeTemplate(1), authorEdges), true, mutation);
        assertInternallyValidButRejected(t);
    }

    @Test
    void actualDuplicateAndIsolatedNodesCannotDisappearFromCompiledInventory() {
        var t = nativeTemplate(1);
        var duplicated = new ArrayList<>(t.nodes());
        duplicated.add(t.nodes().get(1));
        assertInternallyValidButRejected(compiled(nodes(t, duplicated), true));
        var isolated = new ArrayList<>(t.nodes());
        isolated.add(node("isolated", WorkflowNodeType.FORM, Map.of()));
        assertInternallyValidButRejected(compiled(nodes(t, isolated), true));
        assertInternallyValidButRejected(compiled(nodes(t, List.of(t.nodes().getFirst(), t.nodes().getLast())), true));
    }

    @Test
    void missingOrExtraWireEdgesCannotPassUsingOnlyTheSameEndpointSet() {
        var t = compiled(nativeTemplate(1), true, raw -> {
            list(map(raw.get("graph")).get("edges")).add(1, new LinkedHashMap<>(Map.of(
                    "edgeKey", "b", "sourceNodeKey", "start", "sourcePort", "extra", "targetNodeKey", "end")));
            map(raw.get("edgeInputMappings")).put("b", Map.of("mode", "PASSTHROUGH", "entries", List.of()));
        });
        assertInternallyValidButRejected(t);
        var authorEdges = new ArrayList<>(nativeTemplate(1).graphDefinition().edges());
        authorEdges.add(edge("b", "start", "extra", "end"));
        var missing = compiled(edges(nativeTemplate(1), authorEdges), true, raw -> {
            list(map(raw.get("graph")).get("edges")).remove(1);
            map(raw.get("edgeInputMappings")).remove("b");
        });
        assertInternallyValidButRejected(missing);
    }

    @Test
    void wrongButInternallyValidStartOrEndKeysCannotOverrideActualTypes() {
        var t = compiled(nativeTemplate(1), true, raw -> {
            map(raw.get("graph")).put("startNodeKey", "gate");
            map(raw.get("conditions")).clear();
            list(map(raw.get("graph")).get("edges")).get(0).put("targetNodeKey", "start");
            list(map(raw.get("graph")).get("edges")).get(1).put("targetNodeKey", "end");
        });
        assertInternallyValidButRejected(t);
        assertInternallyValidButRejected(compiled(nativeTemplate(1), true, raw -> {
            map(raw.get("graph")).put("endNodeKeys", List.of("gate"));
            map(raw.get("conditions")).clear();
        }));
    }

    @Test
    void actualDuplicateEdgeIsRejectedEvenWhenWireDeduplicatesIt() {
        var authorEdges = new ArrayList<>(nativeTemplate(1).graphDefinition().edges());
        authorEdges.add(authorEdges.getFirst());
        var t = compiled(edges(nativeTemplate(1), authorEdges), true, raw -> {
            var wireEdges = list(map(raw.get("graph")).get("edges"));
            wireEdges.removeLast();
        });
        assertInternallyValidButRejected(t);
    }

    @Test
    void wireOrphanNodeAndExtraEdgeAreRejectedDespiteCoherentHashes() {
        var t = compiled(nativeTemplate(1), true, raw -> {
            list(map(raw.get("graph")).get("edges")).add(1, new LinkedHashMap<>(Map.of(
                    "edgeKey", "b", "sourceNodeKey", "gate", "sourcePort", "extra", "targetNodeKey", "orphan")));
            map(raw.get("edgeInputMappings")).put("b", Map.of("mode", "PASSTHROUGH", "entries", List.of()));
        });
        assertInternallyValidButRejected(t);
    }

    @Test
    void allActualConditionsAndTheirTypesMustExactlyMatchCompiledVariants() {
        assertInternallyValidButRejected(compiled(nativeTemplate(1), true, raw -> map(raw.get("conditions")).clear()));
        var changedType = nodes(nativeTemplate(1), List.of(nativeTemplate(1).nodes().get(0), node("gate", WorkflowNodeType.FORM, Map.of()), nativeTemplate(1).nodes().get(2)));
        assertInternallyValidButRejected(compiled(changedType, true,
                raw -> map(raw.get("conditions")).put("gate", Map.of("executionMode", "LEGACY"))));
        assertInternallyValidButRejected(compiled(nativeTemplate(2), true));
        assertThat(loader.loadSelectedForStart(compiled(nativeTemplate(1), true), 11L, 101L, "flow").snapshot()).isNotNull();
    }

    @Test
    void wrongStartAndEndTypesCannotBeAttestedByWireAlone() {
        var t = nativeTemplate(1);
        var wrongStart = nodes(t, List.of(node("start", WorkflowNodeType.FORM, Map.of()), t.nodes().get(1), t.nodes().get(2)));
        assertInternallyValidButRejected(compiled(wrongStart, true));
        var wrongEnd = nodes(t, List.of(t.nodes().get(0), t.nodes().get(1), node("end", WorkflowNodeType.FORM, Map.of())));
        assertInternallyValidButRejected(compiled(wrongEnd, true, raw -> map(raw.get("graph")).put("endNodeKeys", List.of("end"))));
        var secondStart = nodes(t, List.of(t.nodes().get(0), node("gate", WorkflowNodeType.START, Map.of()), t.nodes().get(2)));
        assertInternallyValidButRejected(compiled(secondStart, true));
    }

    @Test
    void authenticatedOriginalOrderIsRestoredForMixedConditionsLoopForkAndJoin() {
        var t = template(List.of(node("start", WorkflowNodeType.START, Map.of()),
                        node("gate", WorkflowNodeType.CONDITION, Map.of("condition", Map.of("schemaVersion", 1))),
                        node("secondGate", WorkflowNodeType.CONDITION, Map.of("condition", Map.of("schemaVersion", 1))), node("loop", WorkflowNodeType.LOOP, Map.of("condition", Map.of("schemaVersion", 1))),
                        node("fork", WorkflowNodeType.FORK, Map.of()), node("left", WorkflowNodeType.FORM, Map.of()),
                        node("right", WorkflowNodeType.FORM, Map.of()), node("join", WorkflowNodeType.JOIN, Map.of()),
                        node("zend", WorkflowNodeType.END, Map.of()), node("aend", WorkflowNodeType.END, Map.of())),
                List.of(edge("z0", "start", "done", "gate"), edge("z1", "gate", "yes", "secondGate"),
                        edge("a1", "gate", "no", "aend"), edge("z2", "secondGate", "yes", "loop"),
                        edge("a2", "secondGate", "no", "aend"), edge("z3", "loop", "body", "fork"),
                        edge("a3", "loop", "done", "zend"), edge("z4", "fork", "left", "left"),
                        edge("a4", "fork", "right", "right"), edge("z5", "left", "done", "join"),
                        edge("a5", "right", "done", "join"), edge("z6", "join", "done", "loop")));
        var release = loader.loadSelectedForStart(compiled(t, true), 11L, 101L, "flow");
        assertThat(release.snapshot().edges()).extracting(e -> e.edgeKey())
                .containsExactly("a1", "a2", "a3", "a4", "a5", "z0", "z1", "z2", "z3", "z4", "z5", "z6");
        assertThat(release.graph().outgoingEdges("gate")).extracting(e -> e.sourcePort()).containsExactly("yes", "no");
        assertThat(release.graph().outgoingEdges("secondGate")).extracting(e -> e.sourcePort()).containsExactly("yes", "no");
        assertThat(release.graph().outgoingEdges("loop")).extracting(e -> e.sourcePort()).containsExactly("body", "done");
        assertThat(release.graph().outgoingEdges("fork")).extracting(e -> e.sourcePort()).containsExactly("left", "right");
        assertThat(release.graph().incomingEdges("join")).extracting(e -> e.edgeKey()).containsExactly("z5", "a5");
        assertThat(release.graph().endNodeKeys()).containsExactly("zend", "aend");
        assertThat(release.graph().outgoingEdges()).containsKeys("aend", "zend");
        assertThat(release.graph().incomingEdges()).containsKey("start");
        assertThat(release.snapshot().conditions().get("gate")).isInstanceOf(CompiledWorkflowCondition.Native.class);
        assertThat(release.snapshot().conditions().get("secondGate")).isInstanceOf(CompiledWorkflowCondition.Native.class);
        assertThat(release.graph().outgoingEdges("start").getFirst().inputMapping()).isEmpty();
        assertThat(release.template().graphDefinition().edges().getFirst().inputMapping()).containsKey("oldIgnoredMapping");
        verifyNoInteractions(topology);
    }

    @Test
    void decodedMappingPlansAndNestedSnapshotsStayImmutable() {
        var t = compiled(nativeTemplate(1), true, raw -> {
            var entry = new LinkedHashMap<String, Object>(Map.of("targetSegments", List.of("ok"), "sourceSegments", List.of("ok"),
                    "required", true, "sourceType", "BOOLEAN", "sourceNullable", true,
                    "targetType", "BOOLEAN", "targetNullable", true));
            entry.put("sourceElementType", null);
            entry.put("targetElementType", null);
            map(raw.get("edgeInputMappings")).put("z", Map.of("mode", "MAPPED", "entries", List.of(entry)));
        });
        var release = loader.loadSelectedForStart(t, 11L, 101L, "flow");
        var mapping = release.snapshot().edgeInputMappings().get("z");
        assertThat(mapping.entries()).hasSize(1);
        assertThat(mapping.entries().getFirst().targetSegments()).containsExactly("ok");
        assertThatThrownBy(() -> mapping.entries().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> mapping.entries().getFirst().targetSegments().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> release.graph().outgoingEdges("start").clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> release.graph().outgoingEdges().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> release.snapshot().conditions().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> map(release.template().compiledPayload().get("extensions")).clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> ((CompiledWorkflowCondition.Native) release.snapshot().conditions().get("gate")).rules().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void authorConfigExtensionAndListMutationCannotReuseOldRelease() {
        var original = compiled(nativeTemplate(1), true);
        var changed = nodes(original, List.of(original.nodes().getFirst(),
                node("gate", WorkflowNodeType.CONDITION, Map.of("conditionKey", "changed")), original.nodes().getLast()));
        releaseInvalid(() -> loader.loadSelectedForStart(changed, 11L, 101L, "flow"));
        var reordered = new ArrayList<>(original.graphDefinition().edges());
        java.util.Collections.reverse(reordered);
        releaseInvalid(() -> loader.loadSelectedForStart(edges(original, reordered), 11L, 101L, "flow"));
        // Coherently regenerating the wire and author digest accepts the new list order.
        assertThat(loader.loadSelectedForStart(compiled(edges(nativeTemplate(1), reordered), true), 11L, 101L, "flow").snapshot()).isNotNull();
    }

    private void assertInternallyValidButRejected(WorkflowTemplate template) {
        releaseInvalid(() -> loader.loadSelectedForStart(template, 11L, 101L, "flow"));
        verifyNoInteractions(topology);
    }
}
