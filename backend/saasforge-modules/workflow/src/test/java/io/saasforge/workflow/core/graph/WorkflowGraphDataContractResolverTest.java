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

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowGraphDataContractResolverTest {
    private final WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher();

    @Test
    void derivesRealStartConditionAndExactEdgeSnapshotsWithoutOutputLookups() {
        AtomicInteger calls = new AtomicInteger();
        WorkflowTemplate template = template(11L, null, List.of(start(), node("condition", WorkflowNodeType.CONDITION),
                node("end", WorkflowNodeType.END)), List.of(edge("first", "start", "go", "condition"), edge("last", "condition", "yes", "end")));
        var index = resolver(request -> { calls.incrementAndGet(); return Optional.empty(); }).analyze(template);
        assertThat(calls).hasValue(0);
        assertThat(index.owner()).isEqualTo(new WorkflowDataContractOwner(11L, null, "flow", 1, null));
        var input = available(index, WorkflowDataContractSlots.input("condition"));
        assertThat(input.shape().properties()).containsOnlyKeys("n");
        assertThat(input.limits()).isEqualTo(WorkflowDataLimits.startInput());
        assertThat(input.schema().fields()).extracting(WorkflowDataField::path).containsExactly("n");
        assertThat(input.derivation().inputContractIds()).containsExactly(WorkflowDataContractSlots.arrival("first"));
        assertThat(index.requireEdge(index.owner(), index.authoringDigest(), template.graphDefinition().edges().getFirst()).target())
                .isSameAs(available(index, WorkflowDataContractSlots.arrival("first")));
        assertThat(index.contracts().get(WorkflowDataContractSlots.execution("end")))
                .isEqualTo(new WorkflowGraphDataContractIndex.Unavailable(WorkflowGraphDataContractIndex.UnavailableReason.NO_OUTPUT));
        assertThat(index.nodeOutputs().get("end").ports()).isEmpty();
        assertThat(input.contractVersion()).isEqualTo(hasher.dataContractVersion(input.versionInput()));
        assertThat(input.versionInput().canonicalValue()).hasSize(8);
        assertThat(contractValues(resolver().analyze(template))).isEqualTo(contractValues(index));
    }

    @Test
    void providerScopeUsesTwoAppsAndNullableOrExactTenantWithoutCrossOperationCaching() {
        AtomicInteger calls = new AtomicInteger();
        var resolver = resolver(request -> { calls.incrementAndGet(); return Optional.of(output(request, "go")); });
        for (Long app : List.of(11L, 22L)) {
            for (Long tenant : java.util.Arrays.asList(null, 101L, 202L)) {
                var template = template(app, tenant, List.of(start(), node("tool", WorkflowNodeType.TOOL), node("end", WorkflowNodeType.END)),
                        List.of(edge("a", "start", "go", "tool"), edge("b", "tool", "go", "end")));
                var index = resolver.analyze(template);
                assertThat(index.owner()).isEqualTo(WorkflowDataContractOwner.from(template));
                assertThat(available(index, WorkflowDataContractSlots.execution("tool")).shape().properties()).containsOnlyKeys("out");
                assertThat(index.sources().producerBindings().values()).allSatisfy(binding -> {
                    assertThat(binding.appId()).isEqualTo(app);
                    assertThat(binding.tenantId()).isEqualTo(tenant);
                });
            }
        }
        assertThat(calls).hasValue(6);
    }

    @Test
    void providerResolutionCallsEveryProviderAndFreezesUnavailableReasonPerOperation() {
        var template = template(11L, 101L, List.of(start(), node("tool", WorkflowNodeType.TOOL), node("end", WorkflowNodeType.END)),
                List.of(edge("a", "start", "go", "tool"), edge("b", "tool", "go", "end")));
        AtomicInteger failedCalls = new AtomicInteger();
        var failed = resolver(
                request -> { failedCalls.incrementAndGet(); return Optional.empty(); },
                request -> { failedCalls.incrementAndGet(); throw new IllegalStateException("boom"); },
                request -> { failedCalls.incrementAndGet(); return Optional.of(output(request, "go")); },
                request -> { failedCalls.incrementAndGet(); return Optional.of(output(request, "go")); }
        ).analyze(template);
        assertThat(failedCalls).hasValue(4);
        assertThat(reason(failed, WorkflowDataContractSlots.execution("tool")))
                .isEqualTo(WorkflowGraphDataContractIndex.UnavailableReason.PROVIDER_FAILED);
        assertThat(reason(failed, WorkflowDataContractSlots.port("tool", "go")))
                .isEqualTo(WorkflowGraphDataContractIndex.UnavailableReason.PROVIDER_FAILED);

        AtomicInteger ambiguousCalls = new AtomicInteger();
        var ambiguous = resolver(
                request -> { ambiguousCalls.incrementAndGet(); return Optional.of(output(request, "go")); },
                request -> { ambiguousCalls.incrementAndGet(); return Optional.of(output(request, "go")); }
        ).analyze(template);
        assertThat(ambiguousCalls).hasValue(2);
        assertThat(reason(ambiguous, WorkflowDataContractSlots.execution("tool")))
                .isEqualTo(WorkflowGraphDataContractIndex.UnavailableReason.PROVIDER_AMBIGUOUS);

        AtomicInteger missingCalls = new AtomicInteger();
        var missing = resolver(request -> { missingCalls.incrementAndGet(); return Optional.empty(); }).analyze(template);
        assertThat(missingCalls).hasValue(1);
        assertThat(reason(missing, WorkflowDataContractSlots.execution("tool")))
                .isEqualTo(WorkflowGraphDataContractIndex.UnavailableReason.PROVIDER_MISSING);

        AtomicInteger malformedCalls = new AtomicInteger();
        var malformed = resolver(request -> { malformedCalls.incrementAndGet(); return Optional.of(output(request, "other")); }).analyze(template);
        assertThat(malformedCalls).hasValue(1);
        assertThat(reason(malformed, WorkflowDataContractSlots.execution("tool")))
                .isEqualTo(WorkflowGraphDataContractIndex.UnavailableReason.SHAPE_UNREPRESENTABLE);

        var repeated = resolver(request -> Optional.of(output(request, "go"))).analyze(template);
        assertThat(available(repeated, WorkflowDataContractSlots.execution("tool")).shape().properties()).containsOnlyKeys("out");
    }

    @Test
    void badTopologyDoesNotAttestMissingStartProposalOrQueryNewSources() {
        AtomicInteger calls = new AtomicInteger();
        var template = template(11L, null, List.of(node("start", WorkflowNodeType.START), node("end", WorkflowNodeType.END)), List.of());
        assertThatThrownBy(() -> resolver(request -> { calls.incrementAndGet(); return Optional.empty(); }).analyze(template))
                .isInstanceOf(WorkflowGraphValidationException.class);
        assertThat(calls).hasValue(0);
    }

    @Test
    void packagePrivateHandoffRejectsMismatchedGraphBeforeSourceLookup() {
        AtomicInteger calls = new AtomicInteger();
        var template = template(11L, null, List.of(start(), node("end", WorkflowNodeType.END)), List.of(edge("a", "start", "go", "end")));
        var graph = new WorkflowGraphCompiler().compile(template);
        var wrong = new CompiledWorkflowGraph("other_flow", graph.version(), graph.startNodeKey(), graph.endNodeKeys(),
                graph.outgoingEdges(), graph.incomingEdges());
        assertThatThrownBy(() -> resolver(request -> { calls.incrementAndGet(); return Optional.of(output(request, "go")); })
                .analyze(template, wrong, hasher.authoringDigest(template))).isInstanceOf(IllegalArgumentException.class);
        assertThat(calls).hasValue(0);
    }

    @Test
    void endOutgoingPortsRemainNoOutputAndDoNotBlockIndependentProducerDeclarations() {
        AtomicInteger calls = new AtomicInteger();
        var template = template(11L, null, List.of(start(), node("mid_end", WorkflowNodeType.END),
                        node("form", WorkflowNodeType.FORM), node("final_end", WorkflowNodeType.END)),
                List.of(edge("first", "start", "go", "mid_end"), edge("after_end", "mid_end", "again", "form"),
                        edge("finish", "form", "submit", "final_end")));
        var index = resolver(request -> {
            calls.incrementAndGet();
            return Optional.of(output(request, "submit"));
        }).analyze(template);
        assertThat(calls).hasValue(1);
        assertThat(reason(index, WorkflowDataContractSlots.execution("mid_end")))
                .isEqualTo(WorkflowGraphDataContractIndex.UnavailableReason.NO_OUTPUT);
        assertThat(reason(index, WorkflowDataContractSlots.port("mid_end", "again")))
                .isEqualTo(WorkflowGraphDataContractIndex.UnavailableReason.NO_OUTPUT);
        assertThat(reason(index, WorkflowDataContractSlots.arrival("after_end")))
                .isEqualTo(WorkflowGraphDataContractIndex.UnavailableReason.SOURCE_CONTRACT_UNAVAILABLE);
        assertThat(reason(index, WorkflowDataContractSlots.input("form")))
                .isEqualTo(WorkflowGraphDataContractIndex.UnavailableReason.SOURCE_CONTRACT_UNAVAILABLE);
        assertThat(available(index, WorkflowDataContractSlots.execution("form")).shape().properties()).containsOnlyKeys("out");
    }

    @Test
    void authoringAdmissionRejectsConstructedMetadataBeforeTopologyOrStringifyingUnknownValues() {
        Object unknown = new Object() {
            @Override
            public String toString() {
                throw new AssertionError("must not stringify unsupported metadata");
            }
        };
        var template = template(11L, null, List.of(startWithExtraConfig(Map.of("unsupported", unknown)), node("end", WorkflowNodeType.END)),
                List.of(edge("a", "start", "go", "end")));
        assertThatThrownBy(() -> resolver().analyze(template))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid workflow data contract metadata")
                .hasNoCause();
    }

    @Test
    void authoringAdmissionRejectsGraphCountBeforeRequestingNestedMetadata() {
        List<WorkflowNodeTemplate> nodes = new java.util.ArrayList<>();
        nodes.add(start());
        for (int index = 1; index < 256; index++) nodes.add(node("condition_" + index, WorkflowNodeType.CONDITION));
        nodes.add(node("end", WorkflowNodeType.END));
        var template = template(11L, null, nodes, List.of(edge("a", "start", "go", "end")));
        assertThatThrownBy(() -> resolver().analyze(template))
                .isInstanceOf(WorkflowDataContractException.class)
                .extracting("code").isEqualTo(WorkflowDataContractException.Code.WORKFLOW_DATA_CONTRACT_LIMIT);
    }

    @Test
    void sharedSourceTransferUsesDataOnlyRealAttestationAndDoesNotCreateASecondProofType() {
        var template = template(11L, 101L, List.of(start(), node("end", WorkflowNodeType.END)), List.of(edge("a", "start", "go", "end")));
        var actual = new WorkflowStartInputContractAttestor(hasher).attest(template);
        var seed = new WorkflowDataContractTransfer.StartSeed(actual.owner(), actual.mode(), actual.sourceFact(),
                actual.sourceFactId(), actual.shape(), actual.limits());
        var sources = new WorkflowDataContractTransfer.SourceAccess() {
            public WorkflowDataContractTransfer.StartSeed start() { return seed; }
            public WorkflowDataContractTransfer.OutputResolution output(WorkflowNodeDataContractRequest request) { throw new AssertionError(); }
            public Optional<WorkflowDataContractSources.ReducerBinding> reducer(String key) { throw new AssertionError(); }
        };
        var transferred = WorkflowDataContractTransfer.derive(template, new WorkflowGraphCompiler().compile(template), sources, hasher);
        assertThat(contractValues(transferred)).isEqualTo(contractValues(resolver().analyze(template)));
    }

    private Map<String, Object> contractValues(WorkflowGraphDataContractIndex index) {
        Map<String, Object> result = new java.util.TreeMap<>();
        index.contracts().forEach((key, state) -> result.put(key, state instanceof WorkflowGraphDataContractIndex.Available available
                ? Map.of("input", available.contract().versionInput().canonicalValue(), "version", available.contract().contractVersion()) : state));
        return result;
    }

    private WorkflowGraphDataContractResolver resolver(WorkflowNodeOutputContractProvider... providers) {
        return new WorkflowGraphDataContractResolver(new WorkflowGraphCompiler(), new WorkflowStartInputContractAttestor(hasher),
                List.of(providers), WorkflowLoopReducerRegistry.empty(), hasher);
    }

    private WorkflowDataContractSnapshot available(WorkflowGraphDataContractIndex index, String slot) {
        return ((WorkflowGraphDataContractIndex.Available) index.contracts().get(slot)).contract();
    }

    private WorkflowGraphDataContractIndex.UnavailableReason reason(WorkflowGraphDataContractIndex index, String slot) {
        return ((WorkflowGraphDataContractIndex.Unavailable) index.contracts().get(slot)).reason();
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

    private WorkflowTemplate template(Long app, Long tenant, List<WorkflowNodeTemplate> nodes, List<WorkflowGraphEdge> edges) {
        return new WorkflowTemplate(null, app, tenant, "flow", "Flow", WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT,
                null, nodes, Map.of(), new WorkflowGraphDefinition(edges, Map.of(), Map.of()), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowGraphDataContractResolverTest"), java.time.Instant.EPOCH));
    }

    private WorkflowNodeTemplate start() {
        return startWithExtraConfig(Map.of());
    }

    private WorkflowNodeTemplate startWithExtraConfig(Map<String, Object> extraConfig) {
        Map<String, Object> config = new java.util.LinkedHashMap<>(extraConfig);
        config.put("startInput", Map.of("schemaVersion", 1, "mode", "DECLARED", "fields", List.of(
                Map.of("path", "n", "type", "NUMBER", "required", true, "nullable", false))));
        return new WorkflowNodeTemplate("start", "Start", WorkflowNodeType.START, WorkflowOwnerType.PLATFORM, "v", 0, true,
                Map.of(), Map.of(), config, Map.of());
    }

    private WorkflowNodeTemplate node(String key, WorkflowNodeType type) {
        return new WorkflowNodeTemplate(key, key, type, WorkflowOwnerType.PLATFORM, "v", 0, true, Map.of(), Map.of(), Map.of(), Map.of());
    }

    private WorkflowGraphEdge edge(String key, String from, String port, String to) {
        return new WorkflowGraphEdge(key, from, port, to, Map.of());
    }
}
