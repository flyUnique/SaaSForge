package io.saasforge.workflow.core.graph;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowAuthoringGraphSafetyTest {
    private final WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher();

    @Test
    void acceptsMissingEndAloneAndReturnsImmutableAuthoringView() {
        WorkflowTemplate template = template(
                List.of(start(), condition("route", conditionConfig("EXCLUSIVE", List.of()))),
                List.of(edge("start_route", "start", "ok", "route"))
        );

        var view = WorkflowAuthoringGraphSafety.inspect(template, hasher).orElseThrow();

        assertThat(view.owner()).isEqualTo(WorkflowDataContractOwner.from(template));
        assertThat(view.authoringDigest()).isEqualTo(hasher.authoringDigest(template));
        assertThat(view.startNodeKey()).isEqualTo("start");
        assertThat(view.endNodeKeys()).isEmpty();
        assertThat(view.outgoingEdges("start")).extracting(WorkflowGraphEdge::edgeKey).containsExactly("start_route");
        assertThat(view.incomingEdges("route")).extracting(WorkflowGraphEdge::edgeKey).containsExactly("start_route");
        assertThat(view.nodesByKey()).containsOnlyKeys("route", "start");
    }

    @Test
    void rejectsUnsupportedNativeConditionSchemaAndInvalidParentModeOnly() {
        assertThat(WorkflowAuthoringGraphSafety.inspect(template(
                List.of(start(), condition("route", Map.of(
                        "schemaVersion", 2,
                        "mode", "EXCLUSIVE",
                        "rules", List.of()
                ))),
                List.of(edge("start_route", "start", "ok", "route"))
        ), hasher)).isEmpty();

        assertThat(WorkflowAuthoringGraphSafety.inspect(template(
                List.of(start(), condition("route", conditionConfig("SOME", List.of()))),
                List.of(edge("start_route", "start", "ok", "route"))
        ), hasher)).isEmpty();

        Map<String, Object> tolerantCondition = Map.of(
                "schemaVersion", 1,
                "mode", "INCLUSIVE",
                "defaultPort", " bad ",
                "rules", List.of(Map.of(
                        "ruleKey", "r1",
                        "portKey", "yes",
                        "priority", 1,
                        "authoringMode", "UNKNOWN",
                        "expression", Map.of(
                                "providerCode", "aviator",
                                "providerContractVersion", "v1",
                                "dialectVersion", "v1"
                        )
                ))
        );

        assertThat(WorkflowAuthoringGraphSafety.inspect(template(
                List.of(start(), condition("route", tolerantCondition)),
                List.of(edge("start_route", "start", "ok", "route"))
        ), hasher)).isPresent();
    }

    @Test
    void rejectsDisconnectedCyclesByInspectingEveryComponent() {
        WorkflowTemplate template = template(
                List.of(
                        start(),
                        condition("route", conditionConfig("EXCLUSIVE", List.of())),
                        node("unreachable_a", WorkflowNodeType.TOOL),
                        node("unreachable_b", WorkflowNodeType.TOOL)
                ),
                List.of(
                        edge("start_route", "start", "ok", "route"),
                        edge("a_b", "unreachable_a", "ok", "unreachable_b"),
                        edge("b_a", "unreachable_b", "ok", "unreachable_a")
                )
        );

        assertThat(WorkflowAuthoringGraphSafety.inspect(template, hasher)).isEmpty();
    }

    @Test
    void ignoresLoopBackedgesDuringCycleSafetyButRejectsBodyCycles() {
        WorkflowTemplate accepted = template(
                List.of(start(), loop("repeat"), node("task", WorkflowNodeType.TOOL), condition("route", conditionConfig("EXCLUSIVE", List.of()))),
                List.of(
                        edge("start_loop", "start", "ok", "repeat"),
                        edge("loop_body", "repeat", "body", "task"),
                        edge("task_loop", "task", "ok", "repeat"),
                        edge("loop_route", "repeat", "done", "route")
                )
        );
        assertThat(WorkflowAuthoringGraphSafety.inspect(accepted, hasher)).isPresent();

        WorkflowTemplate rejected = template(
                List.of(start(), loop("repeat"), node("task_a", WorkflowNodeType.TOOL), node("task_b", WorkflowNodeType.TOOL),
                        condition("route", conditionConfig("EXCLUSIVE", List.of()))),
                List.of(
                        edge("start_loop", "start", "ok", "repeat"),
                        edge("loop_a", "repeat", "body", "task_a"),
                        edge("a_b", "task_a", "ok", "task_b"),
                        edge("b_a", "task_b", "ok", "task_a"),
                        edge("loop_route", "repeat", "done", "route")
                )
        );

        assertThat(WorkflowAuthoringGraphSafety.inspect(rejected, hasher)).isEmpty();
    }

    @Test
    void rejectsDuplicateAndDanglingIdentitiesButStillLetsAnalysisReportUniqueNativeKeys() {
        WorkflowTemplate duplicate = template(
                List.of(start(), condition("route", conditionConfig("EXCLUSIVE", List.of())),
                        condition("route", conditionConfig("EXCLUSIVE", List.of()))),
                List.of(edge("start_route", "start", "ok", "route"))
        );
        assertThat(WorkflowAuthoringGraphSafety.inspect(duplicate, hasher)).isEmpty();

        WorkflowTemplate dangling = template(
                List.of(start(), condition("route", conditionConfig("EXCLUSIVE", List.of()))),
                List.of(edge("start_route", "start", "ok", "missing"))
        );
        assertThat(WorkflowAuthoringGraphSafety.inspect(dangling, hasher)).isEmpty();
        assertThat(WorkflowAuthoringGraphSafety.uniquelyIdentifiableNativeConditionKeys(dangling))
                .containsExactly("route");
        assertThat(WorkflowAuthoringGraphSafety.uniquelyIdentifiableNativeConditionKeys(duplicate))
                .isEmpty();
    }

    private WorkflowTemplate template(List<WorkflowNodeTemplate> nodes, List<WorkflowGraphEdge> edges) {
        return new WorkflowTemplate(null, 11L, null, "flow", "Flow", WorkflowFlowMode.GRAPH, 1,
                WorkflowTemplateStatus.DRAFT, null, nodes, Map.of(),
                new WorkflowGraphDefinition(edges, Map.of(), Map.of()), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowAuthoringGraphSafetyTest"), java.time.Instant.EPOCH));
    }

    private WorkflowNodeTemplate start() {
        return new WorkflowNodeTemplate("start", "Start", WorkflowNodeType.START, WorkflowOwnerType.PLATFORM, "v", 0, true,
                Map.of(), Map.of(), Map.of("startInput", Map.of("schemaVersion", 1, "mode", "DECLARED", "fields", List.of(
                        Map.of("path", "n", "type", "NUMBER", "required", true, "nullable", false)))), Map.of());
    }

    private WorkflowNodeTemplate condition(String key, Map<String, Object> condition) {
        return new WorkflowNodeTemplate(key, key, WorkflowNodeType.CONDITION, WorkflowOwnerType.PLATFORM, "v", 0, true,
                Map.of(), Map.of(), Map.of("condition", condition), Map.of());
    }

    private WorkflowNodeTemplate node(String key, WorkflowNodeType type) {
        return new WorkflowNodeTemplate(key, key, type, WorkflowOwnerType.PLATFORM, "v", 0, true,
                Map.of(), Map.of(), Map.of(), Map.of());
    }

    private WorkflowNodeTemplate loop(String key) {
        return new WorkflowNodeTemplate(key, key, WorkflowNodeType.LOOP, WorkflowOwnerType.PLATFORM, "v", 0, true,
                Map.of(), Map.of(), Map.of("maxIterations", 2), Map.of());
    }

    private Map<String, Object> conditionConfig(String mode, List<Map<String, Object>> rules) {
        return Map.of("schemaVersion", 1, "mode", mode, "rules", new ArrayList<>(rules));
    }

    private WorkflowGraphEdge edge(String key, String from, String port, String to) {
        return new WorkflowGraphEdge(key, from, port, to, Map.of());
    }
}
