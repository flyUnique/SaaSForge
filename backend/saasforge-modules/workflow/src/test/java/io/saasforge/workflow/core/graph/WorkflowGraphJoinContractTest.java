package io.saasforge.workflow.core.graph;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowGraphJoinContractTest {
    @Test
    void unlikeMappedArrivalsStaySeparateFromTheExactFiveFieldJoinSummary() {
        var start = new WorkflowNodeTemplate("start", "start", WorkflowNodeType.START, WorkflowOwnerType.PLATFORM, "v", 0, true,
                Map.of(), Map.of(), Map.of("startInput", Map.of("schemaVersion", 1, "mode", "DECLARED", "fields", List.of(
                Map.of("path", "left", "type", "NUMBER", "required", true, "nullable", false),
                Map.of("path", "right", "type", "STRING", "required", true, "nullable", false)))), Map.of());
        for (String mode : List.of("ALL", "ANY", "N_OF")) {
            var join = new WorkflowNodeTemplate("join", "join", WorkflowNodeType.JOIN, WorkflowOwnerType.PLATFORM, "v", 0, true,
                    Map.of(), Map.of(), Map.of("joinMode", mode, "requiredArrivals", 2), Map.of());
            var end = new WorkflowNodeTemplate("end", "end", WorkflowNodeType.END, WorkflowOwnerType.PLATFORM, "v", 0, true,
                    Map.of(), Map.of(), Map.of(), Map.of());
            var edges = List.of(new WorkflowGraphEdge("left", "start", "a", "join", mapping("n", "$.left")),
                    new WorkflowGraphEdge("right", "start", "b", "join", mapping("text", "$.right")),
                    new WorkflowGraphEdge("end", "join", "go", "end", Map.of()));
            var template = new WorkflowTemplate(null, 11L, null, "join_flow", "Join", WorkflowFlowMode.GRAPH, 1,
                    WorkflowTemplateStatus.DRAFT, null, List.of(start, join, end), Map.of(),
                    new WorkflowGraphDefinition(edges, Map.of(), Map.of()), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowGraphJoinContractTest"), java.time.Instant.EPOCH));
            var hasher = new WorkflowTemplateContentHasher();
            var index = new WorkflowGraphDataContractResolver(new WorkflowGraphCompiler(), new WorkflowStartInputContractAttestor(hasher),
                    List.of(), WorkflowLoopReducerRegistry.empty(), hasher).analyze(template);
            var left = index.requireEdge(index.owner(), index.authoringDigest(), edges.get(0)).target();
            var right = index.requireEdge(index.owner(), index.authoringDigest(), edges.get(1)).target();
            assertThat(left.schema().fields()).extracting(WorkflowDataField::path).containsExactly("n");
            assertThat(right.schema().fields()).extracting(WorkflowDataField::path).containsExactly("text");
            assertThat(left.derivation().kind()).isEqualTo(WorkflowDataContractDerivation.Kind.MAPPING);
            assertThat(left.versionInput().directMappingSemantics()).isEqualTo(edges.getFirst().inputMapping());
            var summary = ((WorkflowGraphDataContractIndex.Available) index.contracts().get(index.nodeExecutionInputs().get("join"))).contract();
            assertThat(summary.shape().properties()).containsOnlyKeys("arrivedEdges", "joinMode", "requiredArrivals", "frozenExpectedEdges", "frozenAt");
            assertThat(summary.derivation().inputContractIds()).isEmpty();
            assertThat(summary.schema().fields()).allSatisfy(field -> {
                assertThat(field.required()).isTrue();
                assertThat(field.nullable()).isFalse();
                assertThat(field.classification()).isEqualTo(WorkflowDataClassification.NORMAL);
            });
            assertThat(((WorkflowValueShape.ListShape) summary.shape().properties().get("arrivedEdges").shape()).maxItems()).isEqualTo(2);
            assertThat(summary.originFactIds()).doesNotContainAnyElementsOf(left.originFactIds());
            assertThat(index.sources().sourceFacts().values()).filteredOn(fact -> fact instanceof WorkflowDataContractSources.Envelope).hasSize(1);
        }
    }

    private Map<String, Object> mapping(String target, String source) {
        return Map.of(target, Map.of("source", source, "required", true));
    }
}
