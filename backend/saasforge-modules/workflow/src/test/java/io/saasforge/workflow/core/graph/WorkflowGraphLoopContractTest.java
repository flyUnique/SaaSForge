package io.saasforge.workflow.core.graph;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.runtime.WorkflowLoopReduceContext;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducer;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerContract;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.port.graph.WorkflowNodeOutputContractProvider;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowGraphLoopContractTest {
    private final WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher();
    private final WorkflowValueShape.Protection normal = new WorkflowValueShape.Protection(WorkflowDataClassification.NORMAL, true, true);

    @Test
    void invariantLastRetainsStableBackedgeDependenciesWithoutRecursiveVersions() {
        var template = template(Map.of("maxIterations", 10, "outputStrategy", "LAST"));
        var index = resolver(WorkflowLoopReducerRegistry.empty()).analyze(template);
        var carry = available(index, WorkflowDataContractSlots.input("loop"));
        var done = available(index, WorkflowDataContractSlots.port("loop", "done"));
        assertThat(carry.shape()).isEqualTo(done.shape());
        assertThat(carry.contractVersion()).isNotEqualTo(done.contractVersion());
        assertThat(carry.derivation().inputContractIds()).containsExactlyInAnyOrder(
                WorkflowDataContractSlots.arrival("entry"), WorkflowDataContractSlots.arrival("back"));
        assertThat(done.derivation().kind()).isEqualTo(WorkflowDataContractDerivation.Kind.LOOP_LAST);
        assertThat(index.loops().get("loop").backedgeKeys()).containsExactly("back");
        assertThat(index.loops().get("loop").bodyOutputContractIds()).containsExactly(WorkflowDataContractSlots.execution("body"));
        assertThat(index.loops().get("loop").maxCollectedNodeOutputs()).isNull();
        assertThat(index.loops().get("loop").reducerBindingId()).isNull();
        assertThat(index.nodeOutputs().get("loop").ports().get("body").phase()).isEqualTo(WorkflowGraphDataContractIndex.Phase.PRE_AGGREGATION);
        assertThat(index.nodeOutputs().get("loop").ports().get("done").phase()).isEqualTo(WorkflowGraphDataContractIndex.Phase.POST_AGGREGATION);
        var repeated = resolver(WorkflowLoopReducerRegistry.empty()).analyze(template);
        for (String slot : index.contracts().keySet()) {
            if (index.contracts().get(slot) instanceof WorkflowGraphDataContractIndex.Available actual) {
                assertThat(available(repeated, slot).versionInput().canonicalValue()).isEqualTo(actual.contract().versionInput().canonicalValue());
                assertThat(available(repeated, slot).contractVersion()).isEqualTo(actual.contract().contractVersion());
            } else assertThat(repeated.contracts().get(slot)).isEqualTo(index.contracts().get(slot));
        }
    }

    @Test
    void collectUsesTheActualConfiguredCap100AndFullNestedWrapper() {
        var index = resolver(WorkflowLoopReducerRegistry.empty()).analyze(template(Map.of(
                "maxIterations", 10, "maxNodeExecutions", 100, "outputStrategy", "COLLECT")));
        var done = available(index, WorkflowDataContractSlots.port("loop", "done"));
        assertThat(done.shape().properties()).containsOnlyKeys("loopOutputStrategy", "loopNodeKey", "lastOutputRefs", "iterations");
        var iterations = (WorkflowValueShape.ListShape) done.shape().properties().get("iterations").shape();
        assertThat(iterations.maxItems()).isEqualTo(10);
        var outputs = (WorkflowValueShape.ListShape) ((WorkflowValueShape.ObjectShape) iterations.items()).properties().get("nodeOutputs").shape();
        assertThat(outputs.maxItems()).isEqualTo(100);
        assertThat(((WorkflowValueShape.ObjectShape) outputs.items()).properties()).containsOnlyKeys("nodeKey", "outputRefs");
        assertThat(index.loops().get("loop").maxCollectedNodeOutputs()).isEqualTo(100);
        assertThat(done.limits()).isEqualTo(WorkflowDataLimits.nativeMaximums());
        assertThat(done.schema().fields()).extracting(WorkflowDataField::path)
                .containsExactly("lastOutputRefs.n", "loopNodeKey", "loopOutputStrategy");
    }

    @Test
    void collectWithoutExplicitCapUsesFiniteDAGMultiplicityInsteadOfPlatformMaximum() {
        var index = resolver(WorkflowLoopReducerRegistry.empty()).analyze(twoBodyTemplate(Map.of(
                "maxIterations", 10, "outputStrategy", "COLLECT")));
        var done = available(index, WorkflowDataContractSlots.port("loop", "done"));
        var iterations = (WorkflowValueShape.ListShape) done.shape().properties().get("iterations").shape();
        var outputs = (WorkflowValueShape.ListShape) ((WorkflowValueShape.ObjectShape) iterations.items()).properties().get("nodeOutputs").shape();
        assertThat(outputs.maxItems()).isEqualTo(2);
        assertThat(index.loops().get("loop").maxCollectedNodeOutputs()).isEqualTo(2);
        assertThat(index.loops().get("loop").bodyOutputContractIds()).containsExactly(
                WorkflowDataContractSlots.execution("body1"), WorkflowDataContractSlots.execution("body2"));
    }

    @Test
    void collectLimitFailureClearsDoneMetadataWhileKeepingProvedCarryAndBodyContracts() {
        var index = resolver(WorkflowLoopReducerRegistry.empty()).analyze(template(Map.of(
                "maxIterations", 10, "maxNodeExecutions", 513, "outputStrategy", "COLLECT")));
        assertThat(available(index, WorkflowDataContractSlots.input("loop")).shape().properties()).containsOnlyKeys("n");
        assertThat(available(index, WorkflowDataContractSlots.port("loop", "body")).shape().properties()).containsOnlyKeys("n");
        assertThat(available(index, WorkflowDataContractSlots.execution("body")).shape().properties()).containsOnlyKeys("n");
        assertThat(reason(index, WorkflowDataContractSlots.port("loop", "done")))
                .isEqualTo(WorkflowGraphDataContractIndex.UnavailableReason.LIMIT_EXCEEDED);
        assertThat(index.loops().get("loop").maxCollectedNodeOutputs()).isNull();
        assertThat(index.loops().get("loop").reducerBindingId()).isNull();
    }

    @Test
    void lastIgnoresCollectOnlyNodeExecutionCapAndExtraLoopPortsRemainPreAggregation() {
        var index = resolver(WorkflowLoopReducerRegistry.empty()).analyze(extraPortTemplate(Map.of(
                "maxIterations", 10, "maxNodeExecutions", 513, "outputStrategy", "LAST")));
        assertThat(available(index, WorkflowDataContractSlots.port("loop", "done")).shape().properties()).containsOnlyKeys("n");
        assertThat(index.loops().get("loop").maxCollectedNodeOutputs()).isNull();
        assertThat(index.nodeOutputs().get("loop").ports().get("inspect").phase())
                .isEqualTo(WorkflowGraphDataContractIndex.Phase.PRE_AGGREGATION);
        assertThat(available(index, WorkflowDataContractSlots.port("loop", "inspect")).shape().properties()).containsOnlyKeys("n");
    }

    @Test
    void extraLoopPortsDoNotSeedBodyScopeOrIncreaseCollectBound() {
        var index = resolver(WorkflowLoopReducerRegistry.empty()).analyze(extraPortTemplate(Map.of(
                "maxIterations", 10, "outputStrategy", "COLLECT")));
        assertThat(index.loops().get("loop").bodyOutputContractIds()).containsExactly(WorkflowDataContractSlots.execution("body"));
        assertThat(index.loops().get("loop").maxCollectedNodeOutputs()).isEqualTo(1);
        assertThat(index.nodeOutputs().get("loop").ports().get("inspect").phase())
                .isEqualTo(WorkflowGraphDataContractIndex.Phase.PRE_AGGREGATION);
    }

    @Test
    void failedLoopInvariantInvalidatesShapeDependentConsumersButNotIndependentProducerOutput() {
        AtomicInteger providerCalls = new AtomicInteger();
        var index = resolver(WorkflowLoopReducerRegistry.empty(), request -> {
            providerCalls.incrementAndGet();
            return Optional.of(producerOutput(request, "go"));
        }).analyze(toolBodyTemplate(Map.of("maxIterations", 10, "outputStrategy", "LAST")));
        assertThat(providerCalls).hasValue(1);
        assertThat(available(index, WorkflowDataContractSlots.arrival("entry")).shape().properties()).containsOnlyKeys("n");
        assertThat(available(index, WorkflowDataContractSlots.execution("body_tool")).shape().properties()).containsOnlyKeys("out");
        assertThat(reason(index, WorkflowDataContractSlots.input("loop")))
                .isEqualTo(WorkflowGraphDataContractIndex.UnavailableReason.LOOP_CARRY_NOT_INVARIANT);
        assertThat(reason(index, WorkflowDataContractSlots.input("body_tool")))
                .isEqualTo(WorkflowGraphDataContractIndex.UnavailableReason.SOURCE_CONTRACT_UNAVAILABLE);
        assertThat(reason(index, WorkflowDataContractSlots.port("loop", "done")))
                .isEqualTo(WorkflowGraphDataContractIndex.UnavailableReason.LOOP_CARRY_NOT_INVARIANT);
        assertThat(index.loops().get("loop").maxCollectedNodeOutputs()).isNull();
        assertThat(index.loops().get("loop").reducerBindingId()).isNull();
    }

    @Test
    void declaredReduceUsesFrozenEntryWithoutInvokingOrRecollectingAndOverwritesMetadata() {
        AtomicInteger declarations = new AtomicInteger();
        AtomicInteger reductions = new AtomicInteger();
        var contract = new WorkflowLoopReducerContract("sum", "v1", "sha256:" + "a".repeat(64),
                object(Map.of("sum", property(scalar(WorkflowDataType.NUMBER)), "iterationCount", property(scalar(WorkflowDataType.STRING)))),
                object(Map.of("iterationNo", property(scalar(WorkflowDataType.NUMBER)), "nodeOutputs", property(object(Map.of(
                        "body", new WorkflowValueShape.Property(false, bodyShape())))))), WorkflowDataLimits.nativeMaximums());
        WorkflowLoopReducer reducer = new WorkflowLoopReducer() {
            public Map<String, Object> reduce(WorkflowLoopReduceContext context) { reductions.incrementAndGet(); return Map.of("sum", 1); }
            public WorkflowLoopReducerContract outputContract() { declarations.incrementAndGet(); return contract; }
        };
        var registry = WorkflowLoopReducerRegistry.from(Map.of("sum", reducer));
        var index = resolver(registry).analyze(template(Map.of("maxIterations", 10, "maxNodeExecutions", 513,
                "outputStrategy", "REDUCE", "reducerKey", "sum")));
        assertThat(declarations).hasValue(1);
        assertThat(reductions).hasValue(0);
        var done = available(index, WorkflowDataContractSlots.port("loop", "done"));
        assertThat(done.shape().properties()).containsOnlyKeys("sum", "iterationCount", "loopOutputStrategy", "loopNodeKey", "reducerKey", "reducedAt");
        assertThat(((WorkflowValueShape.Scalar) done.shape().properties().get("iterationCount").shape()).type()).isEqualTo(WorkflowDataType.NUMBER);
        assertThat(((WorkflowValueShape.Scalar) contract.outputShape().properties().get("iterationCount").shape()).type()).isEqualTo(WorkflowDataType.STRING);
        assertThat(index.loops().get("loop").maxCollectedNodeOutputs()).isNull();
        assertThat(index.sources().reducerBindings()).containsKey(index.loops().get("loop").reducerBindingId());
        assertThat(index.sources().reducerBindings().values()).extracting(WorkflowDataContractSources.ReducerBinding::declaration).containsExactly(contract);
    }

    @Test
    void reduceAllowsUnusedOptionalBodyDeclarationsAndKeepsConsumedProtectionOnReducerFields() {
        AtomicInteger declarations = new AtomicInteger();
        AtomicInteger reductions = new AtomicInteger();
        var sensitive = new WorkflowValueShape.Protection(WorkflowDataClassification.SENSITIVE, true, true);
        var acceptedOutputs = object(Map.of(
                "body", new WorkflowValueShape.Property(false, object(sensitive, List.of(), Map.of("n",
                        property(scalar(WorkflowDataType.NUMBER, sensitive, List.of()))))),
                "unused", new WorkflowValueShape.Property(false, object(Map.of("ignored", property(scalar(WorkflowDataType.STRING)))))
        ));
        var contract = new WorkflowLoopReducerContract("sum", "v1", "sha256:" + "b".repeat(64),
                object(Map.of("sum", property(scalar(WorkflowDataType.NUMBER)))),
                object(Map.of("iterationNo", property(scalar(WorkflowDataType.NUMBER)),
                        "nodeOutputs", property(acceptedOutputs))), WorkflowDataLimits.nativeMaximums());
        WorkflowLoopReducer reducer = new WorkflowLoopReducer() {
            public Map<String, Object> reduce(WorkflowLoopReduceContext context) { reductions.incrementAndGet(); return Map.of("sum", 1); }
            public WorkflowLoopReducerContract outputContract() { declarations.incrementAndGet(); return contract; }
        };
        var registry = WorkflowLoopReducerRegistry.from(Map.of("sum", reducer));
        var index = resolver(registry, request -> request.node().nodeKey().equals("seed_tool")
                ? Optional.of(producerOutput(request, "to_loop", "n", WorkflowDataType.NUMBER, sensitive, "INTERNAL")) : Optional.empty())
                .analyze(seededReduceTemplate(Map.of("maxIterations", 10, "outputStrategy", "REDUCE", "reducerKey", "sum")));
        assertThat(declarations).hasValue(1);
        assertThat(reductions).hasValue(0);
        var done = available(index, WorkflowDataContractSlots.port("loop", "done"));
        assertThat(done.shape().properties()).containsOnlyKeys("sum", "iterationCount", "loopOutputStrategy", "loopNodeKey", "reducerKey", "reducedAt");
        assertThat(done.schema().fields()).filteredOn(field -> field.path().equals("sum")).singleElement().satisfies(field -> {
            assertThat(field.classification()).isEqualTo(WorkflowDataClassification.SENSITIVE);
            assertThat(field.exposable()).isTrue();
            assertThat(field.writable()).isTrue();
        });
        assertThat(done.schema().fields()).filteredOn(field -> field.path().equals("iterationCount")).singleElement().satisfies(field -> {
            assertThat(field.type()).isEqualTo(WorkflowDataType.NUMBER);
            assertThat(field.classification()).isEqualTo(WorkflowDataClassification.NORMAL);
        });
        assertThat(index.sources().reducerBindings().values()).extracting(WorkflowDataContractSources.ReducerBinding::declaration)
                .containsExactly(contract);
    }

    private WorkflowGraphDataContractResolver resolver(WorkflowLoopReducerRegistry registry) {
        return resolver(registry, new WorkflowNodeOutputContractProvider[0]);
    }

    private WorkflowGraphDataContractResolver resolver(WorkflowLoopReducerRegistry registry, WorkflowNodeOutputContractProvider... providers) {
        return new WorkflowGraphDataContractResolver(new WorkflowGraphCompiler(registry), new WorkflowStartInputContractAttestor(hasher),
                List.of(providers), registry, hasher);
    }

    private WorkflowDataContractSnapshot available(WorkflowGraphDataContractIndex index, String slot) {
        return ((WorkflowGraphDataContractIndex.Available) index.contracts().get(slot)).contract();
    }

    private WorkflowGraphDataContractIndex.UnavailableReason reason(WorkflowGraphDataContractIndex index, String slot) {
        return ((WorkflowGraphDataContractIndex.Unavailable) index.contracts().get(slot)).reason();
    }

    private WorkflowNodeOutputContract producerOutput(WorkflowNodeDataContractRequest request, String port) {
        return producerOutput(request, port, "out", WorkflowDataType.STRING, normal, "PUBLIC");
    }

    private WorkflowNodeOutputContract producerOutput(WorkflowNodeDataContractRequest request, String port, String field,
            WorkflowDataType type, WorkflowValueShape.Protection protection, String sourceLabel) {
        var binding = new WorkflowDataContractSources.ProducerBinding(request.appId(), request.tenantId(), 301L, 401L, "cap", 1, "a".repeat(64));
        String bindingId = WorkflowDataContractSources.producerBindingId(binding, hasher);
        var fact = new WorkflowDataContractSources.RegisteredProducer(request.node().nodeKey(), bindingId, null,
                WorkflowDataContractSources.ClassificationNamespace.AGENT, sourceLabel);
        String factId = WorkflowDataContractSources.factId(fact, hasher);
        var shape = object(protection, List.of(factId), Map.of(field, property(scalar(type, protection, List.of(factId)))));
        return new WorkflowNodeOutputContract(binding, new WorkflowDataContractSources.Catalog(Map.of(factId, fact), Map.of(bindingId, binding), Map.of()),
                shape, Map.of(port, shape), WorkflowDataLimits.nativeMaximums());
    }

    private WorkflowValueShape.Scalar scalar(WorkflowDataType type) { return new WorkflowValueShape.Scalar(type, false, normal, List.of()); }
    private WorkflowValueShape.Scalar scalar(WorkflowDataType type, List<String> facts) { return new WorkflowValueShape.Scalar(type, false, normal, facts); }
    private WorkflowValueShape.Scalar scalar(WorkflowDataType type, WorkflowValueShape.Protection protection, List<String> facts) {
        return new WorkflowValueShape.Scalar(type, false, protection, facts);
    }
    private WorkflowValueShape.Property property(WorkflowValueShape shape) { return new WorkflowValueShape.Property(true, shape); }
    private WorkflowValueShape.ObjectShape object(Map<String, WorkflowValueShape.Property> properties) {
        return new WorkflowValueShape.ObjectShape(false, normal, List.of(), properties);
    }
    private WorkflowValueShape.ObjectShape object(List<String> facts, Map<String, WorkflowValueShape.Property> properties) {
        return new WorkflowValueShape.ObjectShape(false, normal, facts, properties);
    }
    private WorkflowValueShape.ObjectShape object(WorkflowValueShape.Protection protection, List<String> facts,
            Map<String, WorkflowValueShape.Property> properties) {
        return new WorkflowValueShape.ObjectShape(false, protection, facts, properties);
    }
    private WorkflowValueShape.ObjectShape bodyShape() { return object(Map.of("n", property(scalar(WorkflowDataType.NUMBER)))); }

    private WorkflowTemplate template(Map<String, Object> loopConfig) {
        var start = node("start", WorkflowNodeType.START, Map.of("startInput", Map.of("schemaVersion", 1, "mode", "DECLARED", "fields",
                List.of(Map.of("path", "n", "type", "NUMBER", "required", true, "nullable", false)))));
        return new WorkflowTemplate(null, 11L, null, "loop_flow", "Loop", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT,
                null, List.of(start, node("loop", WorkflowNodeType.LOOP, loopConfig), node("body", WorkflowNodeType.CONDITION, Map.of()),
                node("end", WorkflowNodeType.END, Map.of())), Map.of(), new WorkflowGraphDefinition(List.of(
                edge("entry", "start", "go", "loop"), edge("body", "loop", "body", "body"), edge("back", "body", "go", "loop"),
                edge("done", "loop", "done", "end")), Map.of(), Map.of()), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowGraphLoopContractTest"), java.time.Instant.EPOCH));
    }

    private WorkflowTemplate twoBodyTemplate(Map<String, Object> loopConfig) {
        var start = node("start", WorkflowNodeType.START, Map.of("startInput", Map.of("schemaVersion", 1, "mode", "DECLARED", "fields",
                List.of(Map.of("path", "n", "type", "NUMBER", "required", true, "nullable", false)))));
        return new WorkflowTemplate(null, 11L, null, "loop_flow", "Loop", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT,
                null, List.of(start, node("loop", WorkflowNodeType.LOOP, loopConfig), node("body1", WorkflowNodeType.CONDITION, Map.of()),
                node("body2", WorkflowNodeType.CONDITION, Map.of()), node("end", WorkflowNodeType.END, Map.of())), Map.of(),
                new WorkflowGraphDefinition(List.of(edge("entry", "start", "go", "loop"), edge("body", "loop", "body", "body1"),
                        edge("next", "body1", "go", "body2"), edge("back", "body2", "go", "loop"), edge("done", "loop", "done", "end")),
                        Map.of(), Map.of()), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowGraphLoopContractTest"), java.time.Instant.EPOCH));
    }

    private WorkflowTemplate extraPortTemplate(Map<String, Object> loopConfig) {
        var start = node("start", WorkflowNodeType.START, Map.of("startInput", Map.of("schemaVersion", 1, "mode", "DECLARED", "fields",
                List.of(Map.of("path", "n", "type", "NUMBER", "required", true, "nullable", false)))));
        return new WorkflowTemplate(null, 11L, null, "loop_flow", "Loop", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT,
                null, List.of(start, node("loop", WorkflowNodeType.LOOP, loopConfig), node("body", WorkflowNodeType.CONDITION, Map.of()),
                node("observer", WorkflowNodeType.CONDITION, Map.of()), node("end", WorkflowNodeType.END, Map.of()),
                node("observer_end", WorkflowNodeType.END, Map.of())), Map.of(), new WorkflowGraphDefinition(List.of(
                edge("entry", "start", "go", "loop"), edge("body", "loop", "body", "body"), edge("back", "body", "go", "loop"),
                edge("done", "loop", "done", "end"), edge("inspect", "loop", "inspect", "observer"),
                edge("observer_done", "observer", "go", "observer_end")), Map.of(), Map.of()), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowGraphLoopContractTest"), java.time.Instant.EPOCH));
    }

    private WorkflowTemplate toolBodyTemplate(Map<String, Object> loopConfig) {
        var start = node("start", WorkflowNodeType.START, Map.of("startInput", Map.of("schemaVersion", 1, "mode", "DECLARED", "fields",
                List.of(Map.of("path", "n", "type", "NUMBER", "required", true, "nullable", false)))));
        return new WorkflowTemplate(null, 11L, null, "loop_flow", "Loop", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT,
                null, List.of(start, node("loop", WorkflowNodeType.LOOP, loopConfig), node("body_tool", WorkflowNodeType.TOOL, Map.of()),
                node("end", WorkflowNodeType.END, Map.of())), Map.of(), new WorkflowGraphDefinition(List.of(
                edge("entry", "start", "go", "loop"), edge("body", "loop", "body", "body_tool"),
                edge("back", "body_tool", "go", "loop"), edge("done", "loop", "done", "end")), Map.of(), Map.of()),
                Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowGraphLoopContractTest"), java.time.Instant.EPOCH));
    }

    private WorkflowTemplate seededReduceTemplate(Map<String, Object> loopConfig) {
        var start = node("start", WorkflowNodeType.START, Map.of("startInput", Map.of("schemaVersion", 1, "mode", "DECLARED", "fields",
                List.of(Map.of("path", "seed", "type", "NUMBER", "required", true, "nullable", false)))));
        return new WorkflowTemplate(null, 11L, null, "loop_flow", "Loop", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT,
                null, List.of(start, node("seed_tool", WorkflowNodeType.TOOL, Map.of()), node("loop", WorkflowNodeType.LOOP, loopConfig),
                node("body", WorkflowNodeType.CONDITION, Map.of()), node("end", WorkflowNodeType.END, Map.of())), Map.of(),
                new WorkflowGraphDefinition(List.of(edge("seed", "start", "go", "seed_tool"), edge("entry", "seed_tool", "to_loop", "loop"),
                        edge("body", "loop", "body", "body"), edge("back", "body", "go", "loop"), edge("done", "loop", "done", "end")),
                        Map.of(), Map.of()), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowGraphLoopContractTest"), java.time.Instant.EPOCH));
    }

    private WorkflowNodeTemplate node(String key, WorkflowNodeType type, Map<String, Object> config) {
        return new WorkflowNodeTemplate(key, key, type, WorkflowOwnerType.PLATFORM, "v", 0, true, Map.of(), Map.of(), config, Map.of());
    }
    private WorkflowGraphEdge edge(String key, String from, String port, String to) { return new WorkflowGraphEdge(key, from, port, to, Map.of()); }
}
