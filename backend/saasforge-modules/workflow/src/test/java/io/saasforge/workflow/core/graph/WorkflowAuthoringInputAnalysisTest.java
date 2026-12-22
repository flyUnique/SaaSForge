package io.saasforge.workflow.core.graph;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.port.graph.WorkflowNodeOutputContractProvider;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowAuthoringInputAnalysisTest {
    private final WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher();

    @Test
    void strictValidGraphReusesFullTransferInputSnapshot() {
        WorkflowTemplate template = template(List.of(start(), condition("route"), end("done")),
                List.of(edge("start_route", "start", "ok", "route"), edge("route_done", "route", "yes", "done")));

        WorkflowAuthoringInputAnalysis analysis = resolver().analyzeAuthoringInputs(template);
        WorkflowDataContractSnapshot full = available(resolver().analyze(template), WorkflowDataContractSlots.input("route"));

        assertThat(analysis.owner()).isEqualTo(WorkflowDataContractOwner.from(template));
        assertThat(analysis.authoringDigest()).isEqualTo(hasher.authoringDigest(template));
        assertThat(availableInput(analysis, "route").contractVersion()).isEqualTo(full.contractVersion());
        assertThat(availableInput(analysis, "route").versionInput().canonicalValue()).isEqualTo(full.versionInput().canonicalValue());
    }

    @Test
    void safeDraftMissingEndStillAnalyzesNativeConditionInput() {
        WorkflowTemplate template = template(List.of(start(), condition("route")),
                List.of(edge("start_route", "start", "ok", "route")));

        WorkflowAuthoringInputAnalysis analysis = resolver().analyzeAuthoringInputs(template);

        WorkflowDataContractSnapshot input = availableInput(analysis, "route");
        assertThat(input.contractKey()).isEqualTo(WorkflowDataContractSlots.input("route"));
        assertThat(input.shape().properties()).containsOnlyKeys("n");
        assertThat(input.versionInput().canonicalValue()).hasSize(8);
    }

    @Test
    void authoringAnalysisFreezesAndSortsUnavailableInputs() {
        Map<String, WorkflowAuthoringInputAnalysis.Input> source = new LinkedHashMap<>();
        source.put("z", new WorkflowAuthoringInputAnalysis.Unavailable(
                WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY
        ));
        source.put("a", new WorkflowAuthoringInputAnalysis.Unavailable(
                WorkflowAuthoringInputAnalysis.UnavailableReason.DISCONNECTED_INPUT
        ));

        WorkflowAuthoringInputAnalysis analysis = new WorkflowAuthoringInputAnalysis(
                new WorkflowDataContractOwner(11L, null, "flow", 1, null),
                "sha256:" + "a".repeat(64),
                source
        );
        source.put("m", new WorkflowAuthoringInputAnalysis.Unavailable(
                WorkflowAuthoringInputAnalysis.UnavailableReason.INVALID_STRUCTURE
        ));

        assertThat(analysis.inputs().keySet()).containsExactly("a", "z");
        assertThatThrownBy(() -> analysis.inputs().put("b", new WorkflowAuthoringInputAnalysis.Unavailable(
                WorkflowAuthoringInputAnalysis.UnavailableReason.UNPROVED_LOOP
        ))).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void unsafeDraftReportsInvalidStructureOnlyForUnambiguousNativeConditionKeys() {
        WorkflowTemplate dangling = template(List.of(start(), condition("route")),
                List.of(edge("start_route", "start", "ok", "missing")));
        assertThat(unavailable(resolver().analyzeAuthoringInputs(dangling), "route"))
                .isEqualTo(WorkflowAuthoringInputAnalysis.UnavailableReason.INVALID_STRUCTURE);

        WorkflowTemplate duplicateNativeKeys = template(List.of(start(), condition("route"), condition("route")),
                List.of(edge("start_route", "start", "ok", "route")));
        assertThat(resolver().analyzeAuthoringInputs(duplicateNativeKeys).inputs()).isEmpty();
    }

    @Test
    void disconnectedNativeConditionDoesNotDemandDataSources() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowTemplate template = template(
                List.of(start(), node("tool", WorkflowNodeType.TOOL, Map.of()), condition("route")),
                List.of(edge("start_tool", "start", "ok", "tool"))
        );

        WorkflowAuthoringInputAnalysis analysis = resolver(request -> {
            calls.incrementAndGet();
            return Optional.of(output(request, "ok"));
        }).analyzeAuthoringInputs(template);

        assertThat(unavailable(analysis, "route"))
                .isEqualTo(WorkflowAuthoringInputAnalysis.UnavailableReason.DISCONNECTED_INPUT);
        assertThat(calls).hasValue(0);
    }

    @Test
    void nonJoinMultipleIncomingConditionIsAmbiguousBeforeSourceLookup() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowTemplate template = template(
                List.of(start(), node("left", WorkflowNodeType.TOOL, Map.of()), node("right", WorkflowNodeType.TOOL, Map.of()), condition("route")),
                List.of(
                        edge("start_left", "start", "left", "left"),
                        edge("start_right", "start", "right", "right"),
                        edge("left_route", "left", "ok", "route"),
                        edge("right_route", "right", "ok", "route")
                )
        );

        WorkflowAuthoringInputAnalysis analysis = resolver(request -> {
            calls.incrementAndGet();
            return Optional.of(output(request, "ok"));
        }).analyzeAuthoringInputs(template);

        assertThat(unavailable(analysis, "route"))
                .isEqualTo(WorkflowAuthoringInputAnalysis.UnavailableReason.AMBIGUOUS_INPUT);
        assertThat(calls).hasValue(0);
    }

    @Test
    void malformedDemandedMappingBlocksOnlyDependentInputBeforeSourceLookup() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowTemplate template = template(
                List.of(startWithoutInput(), condition("blocked"), condition("direct")),
                List.of(
                        new WorkflowGraphEdge("bad_mapping", "start", "ok", "blocked", Map.of("target", Map.of("source", "$.n"))),
                        edge("start_direct", "start", "ok", "direct")
                )
        );

        WorkflowAuthoringInputAnalysis analysis = resolver(request -> {
            calls.incrementAndGet();
            return Optional.of(output(request, "ok"));
        }).analyzeAuthoringInputs(template);

        assertThat(unavailable(analysis, "blocked"))
                .isEqualTo(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
        assertThat(unavailable(analysis, "direct"))
                .isEqualTo(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
        assertThat(calls).hasValue(0);
    }

    @Test
    void producerOutputCanBeDemandedWithoutResolvingItsExecutionInput() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowTemplate template = template(
                List.of(startWithoutInput(), node("tool", WorkflowNodeType.TOOL, Map.of()), condition("route")),
                List.of(edge("start_tool", "start", "ok", "tool"), edge("tool_route", "tool", "done", "route"))
        );

        WorkflowAuthoringInputAnalysis analysis = resolver(request -> {
            calls.incrementAndGet();
            return Optional.of(output(request, "done"));
        }).analyzeAuthoringInputs(template);

        assertThat(availableInput(analysis, "route").shape().properties()).containsOnlyKeys("out");
        assertThat(calls).hasValue(1);
    }

    @Test
    void providerUnavailableStatesCollapseToUnresolvedDependencyAndCallEveryProviderOnce() {
        WorkflowTemplate template = template(
                List.of(start(), node("tool", WorkflowNodeType.TOOL, Map.of()), condition("route")),
                List.of(edge("start_tool", "start", "ok", "tool"), edge("tool_route", "tool", "done", "route"))
        );

        AtomicInteger failedCalls = new AtomicInteger();
        WorkflowAuthoringInputAnalysis failed = resolver(
                request -> { failedCalls.incrementAndGet(); return Optional.empty(); },
                request -> { failedCalls.incrementAndGet(); throw new IllegalStateException("boom"); },
                request -> { failedCalls.incrementAndGet(); return Optional.of(output(request, "done")); }
        ).analyzeAuthoringInputs(template);
        assertThat(unavailable(failed, "route"))
                .isEqualTo(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
        assertThat(failedCalls).hasValue(3);

        AtomicInteger ambiguousCalls = new AtomicInteger();
        WorkflowAuthoringInputAnalysis ambiguous = resolver(
                request -> { ambiguousCalls.incrementAndGet(); return Optional.of(output(request, "done")); },
                request -> { ambiguousCalls.incrementAndGet(); return Optional.of(output(request, "done")); }
        ).analyzeAuthoringInputs(template);
        assertThat(unavailable(ambiguous, "route"))
                .isEqualTo(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
        assertThat(ambiguousCalls).hasValue(2);
    }

    @Test
    void targetsWhoseOnlyRouteCrossesLoopAreUnprovedWithoutBodyOrReducerLookup() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowTemplate template = template(
                List.of(start(), loop("repeat"), condition("route")),
                List.of(edge("start_loop", "start", "ok", "repeat"), edge("loop_route", "repeat", "body", "route"))
        );

        WorkflowAuthoringInputAnalysis analysis = resolver(request -> {
            calls.incrementAndGet();
            return Optional.of(output(request, "body"));
        }).analyzeAuthoringInputs(template);

        assertThat(unavailable(analysis, "route"))
                .isEqualTo(WorkflowAuthoringInputAnalysis.UnavailableReason.UNPROVED_LOOP);
        assertThat(calls).hasValue(0);
    }

    @Test
    void joinSummaryIsAvailableWithoutArrivalProviders() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowTemplate template = template(
                List.of(start(), node("left", WorkflowNodeType.TOOL, Map.of()), node("right", WorkflowNodeType.TOOL, Map.of()),
                        node("join", WorkflowNodeType.JOIN, Map.of("joinMode", "ANY")), condition("route")),
                List.of(
                        edge("start_left", "start", "left", "left"),
                        edge("start_right", "start", "right", "right"),
                        edge("left_join", "left", "ok", "join"),
                        edge("right_join", "right", "ok", "join"),
                        edge("join_route", "join", "ok", "route")
                )
        );

        WorkflowAuthoringInputAnalysis analysis = resolver(request -> {
            calls.incrementAndGet();
            return Optional.empty();
        }).analyzeAuthoringInputs(template);

        assertThat(availableInput(analysis, "route").shape().properties())
                .containsOnlyKeys("arrivedEdges", "joinMode", "requiredArrivals", "frozenExpectedEdges", "frozenAt");
        assertThat(calls).hasValue(0);
    }

    @Test
    void endOutputDoesNotBlockDownstreamProducerDeclarationWhenProducerIsControlReachable() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowTemplate template = template(
                List.of(start(), end("done"), node("tool", WorkflowNodeType.TOOL, Map.of()), condition("route")),
                List.of(
                        edge("start_done", "start", "ok", "done"),
                        edge("done_tool", "done", "debug", "tool"),
                        edge("tool_route", "tool", "done", "route")
                )
        );

        WorkflowAuthoringInputAnalysis analysis = resolver(request -> {
            calls.incrementAndGet();
            return Optional.of(output(request, "done"));
        }).analyzeAuthoringInputs(template);

        assertThat(availableInput(analysis, "route").shape().properties()).containsOnlyKeys("out");
        assertThat(calls).hasValue(1);
    }

    private WorkflowGraphDataContractResolver resolver(WorkflowNodeOutputContractProvider... providers) {
        return new WorkflowGraphDataContractResolver(new WorkflowGraphCompiler(), new WorkflowStartInputContractAttestor(hasher),
                List.of(providers), WorkflowLoopReducerRegistry.empty(), hasher);
    }

    private WorkflowDataContractSnapshot available(WorkflowGraphDataContractIndex index, String slot) {
        return ((WorkflowGraphDataContractIndex.Available) index.contracts().get(slot)).contract();
    }

    private WorkflowDataContractSnapshot availableInput(WorkflowAuthoringInputAnalysis analysis, String nodeKey) {
        return ((WorkflowAuthoringInputAnalysis.Available) analysis.inputs().get(nodeKey)).snapshot();
    }

    private WorkflowAuthoringInputAnalysis.UnavailableReason unavailable(WorkflowAuthoringInputAnalysis analysis, String nodeKey) {
        return ((WorkflowAuthoringInputAnalysis.Unavailable) analysis.inputs().get(nodeKey)).reason();
    }

    private WorkflowNodeOutputContract output(WorkflowNodeDataContractRequest request, String port) {
        var binding = new WorkflowDataContractSources.ProducerBinding(request.appId(), request.tenantId(), 301L, 401L, "cap", 1, "a".repeat(64));
        String bindingId = WorkflowDataContractSources.producerBindingId(binding, hasher);
        var fact = new WorkflowDataContractSources.RegisteredProducer(request.node().nodeKey(), bindingId, null,
                WorkflowDataContractSources.ClassificationNamespace.AGENT, "PUBLIC");
        String factId = WorkflowDataContractSources.factId(fact, hasher);
        var protection = new WorkflowValueShape.Protection(WorkflowDataClassification.NORMAL, true, true);
        var shape = new WorkflowValueShape.ObjectShape(false, protection, List.of(factId), Map.of("out",
                new WorkflowValueShape.Property(true, new WorkflowValueShape.Scalar(WorkflowDataType.STRING, false, protection, List.of(factId)))));
        return new WorkflowNodeOutputContract(binding, new WorkflowDataContractSources.Catalog(Map.of(factId, fact), Map.of(bindingId, binding), Map.of()),
                shape, Map.of(port, shape), WorkflowDataLimits.nativeMaximums());
    }

    private WorkflowTemplate template(List<WorkflowNodeTemplate> nodes, List<WorkflowGraphEdge> edges) {
        return new WorkflowTemplate(null, 11L, null, "flow", "Flow", WorkflowFlowMode.GRAPH, 1,
                WorkflowTemplateStatus.DRAFT, null, nodes, Map.of(),
                new WorkflowGraphDefinition(edges, Map.of(), Map.of()), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowAuthoringInputAnalysisTest"), java.time.Instant.EPOCH));
    }

    private WorkflowNodeTemplate start() {
        return start(Map.of("startInput", Map.of("schemaVersion", 1, "mode", "DECLARED", "fields", List.of(
                Map.of("path", "n", "type", "NUMBER", "required", true, "nullable", false)))));
    }

    private WorkflowNodeTemplate startWithoutInput() {
        return start(Map.of());
    }

    private WorkflowNodeTemplate start(Map<String, Object> config) {
        return new WorkflowNodeTemplate("start", "Start", WorkflowNodeType.START, WorkflowOwnerType.PLATFORM, "v", 0, true,
                Map.of(), Map.of(), config, Map.of());
    }

    private WorkflowNodeTemplate condition(String key) {
        return node(key, WorkflowNodeType.CONDITION, Map.of("condition", Map.of(
                "schemaVersion", 1,
                "mode", "EXCLUSIVE",
                "rules", new ArrayList<>()
        )));
    }

    private WorkflowNodeTemplate end(String key) {
        return node(key, WorkflowNodeType.END, Map.of());
    }

    private WorkflowNodeTemplate loop(String key) {
        return node(key, WorkflowNodeType.LOOP, Map.of("maxIterations", 2));
    }

    private WorkflowNodeTemplate node(String key, WorkflowNodeType type, Map<String, Object> config) {
        return new WorkflowNodeTemplate(key, key, type, WorkflowOwnerType.PLATFORM, "v", 0, true,
                Map.of(), Map.of(), config, Map.of());
    }

    private WorkflowGraphEdge edge(String key, String from, String port, String to) {
        return new WorkflowGraphEdge(key, from, port, to, Map.of());
    }
}
