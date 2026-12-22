package io.saasforge.workflow.core.graph;

import org.junit.jupiter.api.Test;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.core.graph.WorkflowGraphDataContractIndex.Available;
import io.saasforge.workflow.core.graph.WorkflowGraphDataContractIndex.EdgeArrival;
import io.saasforge.workflow.core.graph.WorkflowGraphDataContractIndex.NodeOutput;
import io.saasforge.workflow.core.graph.WorkflowGraphDataContractIndex.Phase;
import io.saasforge.workflow.core.graph.WorkflowGraphDataContractIndex.Port;
import io.saasforge.workflow.core.graph.WorkflowGraphDataContractIndex.State;
import io.saasforge.workflow.core.graph.WorkflowGraphDataContractIndex.Unavailable;
import io.saasforge.workflow.core.graph.WorkflowGraphDataContractIndex.UnavailableReason;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowGraphDataContractIndexTest {
    private static final String AUTHOR = "sha256:" + "a".repeat(64);
    private static final WorkflowDataContractOwner OWNER = new WorkflowDataContractOwner(11L, null, "flow", 1, null);
    private static final WorkflowTemplateContentHasher HASHER = new WorkflowTemplateContentHasher();
    private static final WorkflowValueShape.Protection NORMAL = new WorkflowValueShape.Protection(WorkflowDataClassification.NORMAL, true, true);
    private static final WorkflowDataContractSources.Catalog EMPTY = new WorkflowDataContractSources.Catalog(Map.of(), Map.of(), Map.of());

    @Test
    void exactEdgeViewUsesSourcePortAndThisArrivalAndKeepsOwnerAndAuthorMapIdentity() {
        Fixture fixture = new Fixture();
        WorkflowGraphDataContractIndex index = fixture.build();
        WorkflowResolvedEdgeContracts view = index.requireEdge(OWNER, AUTHOR, fixture.edge);
        assertThat(view.owner()).isEqualTo(OWNER);
        assertThat(view.authoringDigest()).isEqualTo(AUTHOR);
        assertThat(view.edge()).isEqualTo(fixture.edge);
        assertThat(view.source().contractKey()).isEqualTo("port:5:start:7:success");
        assertThat(view.target().contractKey()).isEqualTo("arrival:1:e");
        assertThat(view.target()).isNotSameAs(((Available) index.contracts().get("in:3:end")).contract());
        for (WorkflowDataContractOwner other : List.of(new WorkflowDataContractOwner(12L, null, "flow", 1, null),
                new WorkflowDataContractOwner(11L, 1L, "flow", 1, null), new WorkflowDataContractOwner(11L, null, "other", 1, null),
                new WorkflowDataContractOwner(11L, null, "flow", 2, null), new WorkflowDataContractOwner(11L, null, "flow", 1, 9L))) {
            assertThatThrownBy(() -> index.requireEdge(other, AUTHOR, fixture.edge)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> index.requireEdge(OWNER, "sha256:" + "b".repeat(64), fixture.edge)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> index.requireEdge(OWNER, AUTHOR, new WorkflowGraphEdge("e", "start", "success", "end",
                Map.of("x", Map.of("source", "$", "required", true))))).isInstanceOf(IllegalArgumentException.class);
        fixture.contracts.clear(); fixture.outputs.clear(); fixture.inputs.clear(); fixture.arrivals.clear();
        assertThat(index.contracts()).hasSize(6);
        assertThatThrownBy(() -> index.nodeOutputs().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> index.nodeOutputs().get("start").ports().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void indexRejectsEveryMissingOrExtraSlotAndDanglingReferencesWithoutTopologyClaims() {
        for (String key : new Fixture().contracts.keySet()) {
            Fixture fixture = new Fixture(); fixture.contracts.remove(key);
            assertThatThrownBy(fixture::build).isInstanceOf(IllegalArgumentException.class);
        }
        Fixture extra = new Fixture(); extra.contracts.put("in:5:extra", available("in:5:extra"));
        assertThatThrownBy(extra::build).isInstanceOf(IllegalArgumentException.class);
        Fixture wrongInput = new Fixture(); wrongInput.inputs.put("end", "arrival:1:e");
        assertThatThrownBy(wrongInput::build).isInstanceOf(IllegalArgumentException.class);
        Fixture wrongArrival = new Fixture(); wrongArrival.arrivals.put("e", new EdgeArrival("start", "success", "end", "port:5:start:7:success", "in:3:end"));
        assertThatThrownBy(wrongArrival::build).isInstanceOf(IllegalArgumentException.class);
        Fixture reference = new Fixture(); reference.contracts.put("in:5:start", available("in:5:start", "in:7:missing"));
        assertThatThrownBy(reference::build).isInstanceOf(IllegalArgumentException.class);
        Fixture wrongPhase = new Fixture(); wrongPhase.outputs.put("start", new NodeOutput("exec:5:start", null,
                Map.of("success", new Port(Phase.PRE_AGGREGATION, "port:5:start:7:success"))));
        assertThatThrownBy(wrongPhase::build).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unavailableSourceOrArrivalNeverReturnsAnEmptyAvailableContract() {
        for (String key : List.of("port:5:start:7:success", "arrival:1:e")) {
            Fixture fixture = new Fixture(); fixture.contracts.put(key, new Unavailable(UnavailableReason.SOURCE_CONTRACT_UNAVAILABLE));
            WorkflowGraphDataContractIndex index = fixture.build();
            assertThatThrownBy(() -> index.requireEdge(OWNER, AUTHOR, fixture.edge))
                    .isInstanceOf(WorkflowDataSchemaUnavailableException.class).hasMessage("Workflow data schema is unavailable").hasCause(null);
        }
    }

    @Test
    void producerScopeAcceptsMatchingTenantAndSharedBindingsForBothAppsAndOwnerIdStates() {
        for (long app : List.of(11L, 22L)) {
            for (Long templateId : new Long[]{null, 99L}) {
                for (Long tenant : new Long[]{null, 101L, 202L}) {
                    var owner = new WorkflowDataContractOwner(app, tenant, "flow", 1, templateId);
                    for (Long producerTenant : tenant == null ? new Long[]{null} : new Long[]{null, tenant}) {
                        WorkflowGraphDataContractIndex index = producerFixture(app, producerTenant).build(owner);
                        assertThat(index.owner()).isEqualTo(owner);
                        var binding = index.sources().producerBindings().values().iterator().next();
                        assertThat(index.sources().producerBindings()).hasSize(1);
                        assertThat(binding.appId()).isEqualTo(app);
                        assertThat(binding.tenantId()).isEqualTo(producerTenant);
                        assertThat(binding.resourceId()).isEqualTo(301L);
                        assertThat(binding.resourceVersionId()).isEqualTo(401L);
                        var output = index.nodeOutputs().get("start");
                        assertThat(index.sources().producerBindings()).containsOnlyKeys(output.producerBindingId());
                        var snapshot = ((Available) index.contracts().get("exec:5:start")).contract();
                        assertThat(snapshot.derivation().kind()).isEqualTo(WorkflowDataContractDerivation.Kind.PRODUCER);
                        assertThat(snapshot.originFactIds()).containsExactlyElementsOf(index.sources().sourceFacts().keySet());
                        assertThat(snapshot.shape().properties()).containsOnlyKeys("result");
                        assertThat(snapshot.schema().fields()).extracting(WorkflowDataField::path).containsExactly("result");
                    }
                }
            }
        }
    }

    @Test
    void producerScopeRejectsForeignAppEvenForMatchingTenantOrSharedBindings() {
        for (long producerApp : List.of(11L, 22L)) {
            long foreignApp = producerApp == 11L ? 22L : 11L;
            for (Long templateId : new Long[]{null, 99L}) {
                for (Long tenant : new Long[]{null, 101L, 202L}) {
                    Fixture fixture = producerFixture(producerApp, tenant);
                    var matching = new WorkflowDataContractOwner(producerApp, tenant, "flow", 1, templateId);
                    assertThat(fixture.build(matching).sources().producerBindings()).hasSize(1);
                    assertProducerScopeRejected(fixture, new WorkflowDataContractOwner(foreignApp, tenant, "flow", 1, templateId));
                }
            }
        }
    }

    @Test
    void producerScopeRejectsForeignTenantWithinEitherAppWithoutDefaultFallback() {
        for (long app : List.of(11L, 22L)) {
            for (Long templateId : new Long[]{null, 99L}) {
                for (long producerTenant : List.of(101L, 202L)) {
                    long foreignTenant = producerTenant == 101L ? 202L : 101L;
                    Fixture fixture = producerFixture(app, producerTenant);
                    var matching = new WorkflowDataContractOwner(app, producerTenant, "flow", 1, templateId);
                    assertThat(fixture.build(matching).sources().producerBindings()).hasSize(1);
                    assertProducerScopeRejected(fixture, new WorkflowDataContractOwner(app, foreignTenant, "flow", 1, templateId));
                }
            }
        }
    }

    @Test
    void appScopedOwnerCannotRetainTenantOwnedProducerInEitherAppOrOwnerIdState() {
        for (long app : List.of(11L, 22L)) {
            for (Long templateId : new Long[]{null, 99L}) {
                for (long producerTenant : List.of(101L, 202L)) {
                    Fixture fixture = producerFixture(app, producerTenant);
                    var matching = new WorkflowDataContractOwner(app, producerTenant, "flow", 1, templateId);
                    assertThat(fixture.build(matching).sources().producerBindings()).hasSize(1);
                    assertProducerScopeRejected(fixture, new WorkflowDataContractOwner(app, null, "flow", 1, templateId));
                }
            }
        }
    }

    private static void assertProducerScopeRejected(Fixture fixture, WorkflowDataContractOwner owner) {
        assertThatThrownBy(() -> fixture.build(owner)).isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid workflow data contract metadata").hasCause(null)
                .satisfies(error -> assertThat(error.getSuppressed()).isEmpty());
    }

    private static Fixture producerFixture(long app, Long tenant) {
        var binding = new WorkflowDataContractSources.ProducerBinding(app, tenant, 301L, 401L, "fixture.producer", 1, "b".repeat(64));
        String bindingId = WorkflowDataContractSources.producerBindingId(binding, HASHER);
        var fact = new WorkflowDataContractSources.RegisteredProducer("start", bindingId, null,
                WorkflowDataContractSources.ClassificationNamespace.AGENT, "PUBLIC");
        String factId = WorkflowDataContractSources.factId(fact, HASHER);
        Fixture fixture = new Fixture();
        fixture.sources = new WorkflowDataContractSources.Catalog(Map.of(factId, fact), Map.of(bindingId, binding), Map.of());
        var shape = new WorkflowValueShape.ObjectShape(false, NORMAL, List.of(factId), Map.of("result",
                new WorkflowValueShape.Property(true, new WorkflowValueShape.Scalar(WorkflowDataType.STRING, false, NORMAL, List.of()))));
        var snapshot = new WorkflowDataContractSnapshot(new WorkflowDataContractSnapshot.VersionInput(AUTHOR, "exec:5:start",
                shape, WorkflowDataLimits.nativeMaximums(), fixture.sources,
                new WorkflowDataContractDerivation(WorkflowDataContractDerivation.Kind.PRODUCER, List.of(), List.of(factId), null), null), HASHER);
        fixture.contracts.put("exec:5:start", new Available(snapshot));
        fixture.outputs.put("start", new NodeOutput("exec:5:start", bindingId, fixture.outputs.get("start").ports()));
        return fixture;
    }

    @Test
    void endOutgoingMetadataRetainsRealPortAndUnavailableArrivalSlots() {
        Fixture fixture = new Fixture();
        WorkflowGraphEdge edge = new WorkflowGraphEdge("after", "end", "success", "form", Map.of());
        fixture.edges.put("after", edge);
        fixture.inputs.put("form", "in:4:form");
        fixture.outputs.put("form", new NodeOutput("exec:4:form", null, Map.of()));
        fixture.outputs.put("end", new NodeOutput("exec:3:end", null, Map.of("success", new Port(Phase.DIRECT, "port:3:end:7:success"))));
        fixture.arrivals.put("after", new EdgeArrival("end", "success", "form", "port:3:end:7:success", "arrival:5:after"));
        fixture.contracts.put("port:3:end:7:success", new Unavailable(UnavailableReason.NO_OUTPUT));
        fixture.contracts.put("arrival:5:after", new Unavailable(UnavailableReason.SOURCE_CONTRACT_UNAVAILABLE));
        fixture.contracts.put("in:4:form", new Unavailable(UnavailableReason.SOURCE_CONTRACT_UNAVAILABLE));
        fixture.contracts.put("exec:4:form", new Unavailable(UnavailableReason.PROVIDER_MISSING));
        WorkflowGraphDataContractIndex index = fixture.build();
        assertThat(index.contracts()).hasSize(10);
        assertThat(index.nodeOutputs().get("end").ports()).containsKey("success");
        assertThat(index.contracts().get("port:3:end:7:success")).isEqualTo(new Unavailable(UnavailableReason.NO_OUTPUT));
        assertThatThrownBy(() -> index.requireEdge(OWNER, AUTHOR, edge)).isInstanceOf(WorkflowDataSchemaUnavailableException.class);
    }

    private static Available available(String key, String... references) {
        return available(key, new WorkflowValueShape.ObjectShape(false, NORMAL, List.of(), Map.of()), references);
    }

    @Test
    void loopAllNonDonePortsArePreAggregationAndFailedDoneKeepsCarryBodyButNoPartialMetadata() {
        Fixture fixture = loopFixture();
        fixture.loops.put("start", loop(WorkflowLoopOutputConfig.OutputStrategy.LAST, null, null));
        assertThat(fixture.build().nodeOutputs().get("start").ports()).containsEntry("extra",
                new Port(Phase.PRE_AGGREGATION, "port:5:start:5:extra"));
        for (Phase invalid : List.of(Phase.DIRECT, Phase.POST_AGGREGATION)) {
            Fixture wrong = loopFixture(); wrong.loops.putAll(fixture.loops);
            Map<String, Port> ports = new TreeMap<>(wrong.outputs.get("start").ports());
            ports.put("extra", new Port(invalid, "port:5:start:5:extra"));
            wrong.outputs.put("start", new NodeOutput("exec:5:start", null, ports));
            assertThatThrownBy(wrong::build).isInstanceOf(IllegalArgumentException.class);
        }
        for (WorkflowLoopOutputConfig.OutputStrategy strategy : WorkflowLoopOutputConfig.OutputStrategy.values()) {
            Fixture unavailable = loopFixture();
            unavailable.contracts.put("port:5:start:4:done", new Unavailable(UnavailableReason.LOOP_REDUCER_CONTRACT_UNAVAILABLE));
            unavailable.loops.put("start", loop(strategy, null, null));
            WorkflowGraphDataContractIndex index = unavailable.build();
            assertThat(index.contracts().get("in:5:start")).isInstanceOf(Available.class);
            assertThat(index.contracts().get("port:5:start:4:body")).isInstanceOf(Available.class);
            assertThat(index.loops().get("start").maxIterations()).isEqualTo(513);
            unavailable.loops.put("start", loop(strategy, null, 1));
            assertThatThrownBy(unavailable::build).isInstanceOf(IllegalArgumentException.class);
            unavailable.loops.put("start", loop(strategy, AUTHOR, null));
            assertThatThrownBy(unavailable::build).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void loopCollectBoundMustMatchActualWrapperAndLastReduceRejectIt() {
        Fixture fixture = loopFixture();
        var item = new WorkflowValueShape.ObjectShape(false, NORMAL, List.of(), Map.of());
        var outputs = new WorkflowValueShape.ListShape(false, NORMAL, List.of(), 0, 7, item);
        var iteration = new WorkflowValueShape.ObjectShape(false, NORMAL, List.of(), Map.of("nodeOutputs", new WorkflowValueShape.Property(true, outputs)));
        var root = new WorkflowValueShape.ObjectShape(false, NORMAL, List.of(), Map.of("iterations", new WorkflowValueShape.Property(true,
                new WorkflowValueShape.ListShape(false, NORMAL, List.of(), 0, 8, iteration))));
        fixture.contracts.put("port:5:start:4:done", available("port:5:start:4:done", root));
        fixture.loops.put("start", loop(WorkflowLoopOutputConfig.OutputStrategy.COLLECT, null, 7));
        assertThat(fixture.build().loops().get("start").maxCollectedNodeOutputs()).isEqualTo(7);
        for (Integer bound : new Integer[]{null, 6, 8}) {
            fixture.loops.put("start", loop(WorkflowLoopOutputConfig.OutputStrategy.COLLECT, null, bound));
            assertThatThrownBy(fixture::build).isInstanceOf(IllegalArgumentException.class);
        }
        for (int bound : List.of(0, 513)) assertThatThrownBy(() -> loop(WorkflowLoopOutputConfig.OutputStrategy.COLLECT, null, bound))
                .isInstanceOf(IllegalArgumentException.class);
        for (WorkflowLoopOutputConfig.OutputStrategy strategy : List.of(WorkflowLoopOutputConfig.OutputStrategy.LAST, WorkflowLoopOutputConfig.OutputStrategy.REDUCE)) {
            fixture.loops.put("start", loop(strategy, null, 7));
            assertThatThrownBy(fixture::build).isInstanceOf(IllegalArgumentException.class);
        }
        fixture.loops.put("start", loop(WorkflowLoopOutputConfig.OutputStrategy.REDUCE, AUTHOR, null));
        assertThatThrownBy(fixture::build).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void loopLocalReferenceAndIterationGrammarRejectDanglingOrMisidentifiedSlots() {
        assertThatThrownBy(() -> new WorkflowGraphDataContractIndex.Loop(WorkflowLoopOutputConfig.OutputStrategy.LAST,
                "in:5:start", "port:5:start:4:body", "port:5:start:4:done", List.of(), List.of(), null, 0, null))
                .isInstanceOf(IllegalArgumentException.class);
        Fixture fixture = loopFixture();
        fixture.loops.put("start", new WorkflowGraphDataContractIndex.Loop(WorkflowLoopOutputConfig.OutputStrategy.LAST,
                "in:3:end", "port:5:start:4:body", "port:5:start:4:done", List.of(), List.of(), null, 1, null));
        assertThatThrownBy(fixture::build).isInstanceOf(IllegalArgumentException.class);
        fixture.loops.put("start", new WorkflowGraphDataContractIndex.Loop(WorkflowLoopOutputConfig.OutputStrategy.LAST,
                "in:5:start", "port:5:start:4:body", "port:5:start:4:done", List.of("exec:7:missing"), List.of(), null, 1, null));
        assertThatThrownBy(fixture::build).isInstanceOf(IllegalArgumentException.class);
        fixture.loops.put("start", new WorkflowGraphDataContractIndex.Loop(WorkflowLoopOutputConfig.OutputStrategy.LAST,
                "in:5:start", "port:5:start:4:body", "port:5:start:4:done", List.of(), List.of("body"), null, 1, null));
        assertThatThrownBy(fixture::build).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aggregateShapeBudgetCountsSharedSubtreesAtEverySlotPosition() {
        Map<String, WorkflowValueShape.Property> properties = new TreeMap<>();
        var shared = new WorkflowValueShape.Scalar(WorkflowDataType.STRING, false, NORMAL, List.of());
        for (int i = 0; i < 255; i++) properties.put("hidden:" + i, new WorkflowValueShape.Property(true, shared));
        var shape = new WorkflowValueShape.ObjectShape(false, NORMAL, List.of(), properties);
        Map<String, State> contracts = new TreeMap<>();
        Map<String, String> inputs = new TreeMap<>();
        Map<String, NodeOutput> outputs = new TreeMap<>();
        for (int i = 0; i < 8; i++) {
            String node = "n" + i;
            inputs.put(node, WorkflowDataContractSlots.input(node));
            outputs.put(node, new NodeOutput(WorkflowDataContractSlots.execution(node), null, Map.of()));
            contracts.put(WorkflowDataContractSlots.input(node), available(WorkflowDataContractSlots.input(node), shape));
            contracts.put(WorkflowDataContractSlots.execution(node), available(WorkflowDataContractSlots.execution(node), shape));
        }
        assertThat(new WorkflowGraphDataContractIndex(OWNER, AUTHOR, WorkflowStartInputContractAttestor.Mode.EMPTY, "n0",
                contracts, inputs, outputs, Map.of(), Map.of(), EMPTY, Map.of()).contracts()).hasSize(16);
        inputs.put("n8", "in:2:n8"); outputs.put("n8", new NodeOutput("exec:2:n8", null, Map.of()));
        contracts.put("in:2:n8", available("in:2:n8")); contracts.put("exec:2:n8", new Unavailable(UnavailableReason.NO_OUTPUT));
        assertThatThrownBy(() -> new WorkflowGraphDataContractIndex(OWNER, AUTHOR, WorkflowStartInputContractAttestor.Mode.EMPTY, "n0",
                contracts, inputs, outputs, Map.of(), Map.of(), EMPTY, Map.of())).isInstanceOf(WorkflowDataContractException.class)
                .extracting("code").isEqualTo(WorkflowDataContractException.Code.WORKFLOW_DATA_CONTRACT_LIMIT);
    }

    @Test
    void exactNodeAndEdgeCountCapsAcceptBoundaryAndRejectNextPosition() {
        Map<String, State> contracts = new TreeMap<>();
        Map<String, String> inputs = new TreeMap<>();
        Map<String, NodeOutput> outputs = new TreeMap<>();
        for (int i = 0; i <= 256; i++) {
            String node = "n" + i;
            if (i == 256) assertThat(new WorkflowGraphDataContractIndex(OWNER, AUTHOR, WorkflowStartInputContractAttestor.Mode.EMPTY, "n0",
                    contracts, inputs, outputs, Map.of(), Map.of(), EMPTY, Map.of()).nodeOutputs()).hasSize(256);
            inputs.put(node, WorkflowDataContractSlots.input(node));
            outputs.put(node, new NodeOutput(WorkflowDataContractSlots.execution(node), null, Map.of()));
            contracts.put(WorkflowDataContractSlots.input(node), new Unavailable(UnavailableReason.NO_OUTPUT));
            contracts.put(WorkflowDataContractSlots.execution(node), new Unavailable(UnavailableReason.NO_OUTPUT));
        }
        assertThatThrownBy(() -> new WorkflowGraphDataContractIndex(OWNER, AUTHOR, WorkflowStartInputContractAttestor.Mode.EMPTY, "n0",
                contracts, inputs, outputs, Map.of(), Map.of(), EMPTY, Map.of())).isInstanceOf(WorkflowDataContractException.class);
        Fixture fixture = new Fixture();
        fixture.edges.clear(); fixture.arrivals.clear(); fixture.contracts.remove("arrival:1:e");
        fixture.contracts.put("in:3:end", available("in:3:end"));
        for (int i = 0; i <= 512; i++) {
            if (i == 512) assertThat(fixture.build().edgeArrivals()).hasSize(512);
            String edge = "e" + i;
            fixture.edges.put(edge, new WorkflowGraphEdge(edge, "start", "success", "end", Map.of()));
            fixture.arrivals.put(edge, new EdgeArrival("start", "success", "end", "port:5:start:7:success", WorkflowDataContractSlots.arrival(edge)));
            fixture.contracts.put(WorkflowDataContractSlots.arrival(edge), new Unavailable(UnavailableReason.SOURCE_CONTRACT_UNAVAILABLE));
        }
        assertThatThrownBy(fixture::build).isInstanceOf(WorkflowDataContractException.class);
    }

    private static WorkflowGraphDataContractIndex.Loop loop(WorkflowLoopOutputConfig.OutputStrategy strategy, String binding, Integer bound) {
        return new WorkflowGraphDataContractIndex.Loop(strategy, "in:5:start", "port:5:start:4:body", "port:5:start:4:done",
                List.of("exec:3:end"), List.of(), binding, 513, bound);
    }

    @Test
    void exactInternalByteBudgetIncludesFullOriginalAuthorMapAndCountsUtf8Escapes() throws Exception {
        // Independent test-only value mirrors the documented private budget ingredients, not a wire API.
        for (boolean includeVersions : List.of(false, true)) {
            Fixture fixture = new Fixture();
            fixture.contracts.replaceAll((key, value) -> new Unavailable(UnavailableReason.NO_OUTPUT));
            Map<String, Object> owner = new TreeMap<>();
            owner.put("appId", "11"); owner.put("tenantId", null); owner.put("flowCode", "flow"); owner.put("templateVersion", 1); owner.put("templateId", null);
            Map<String, Object> states = new TreeMap<>(); fixture.contracts.keySet().forEach(key -> states.put(key, Map.of("reason", "NO_OUTPUT")));
            Map<String, Object> startOutput = new TreeMap<>();
            startOutput.put("executionOutputContractId", "exec:5:start"); startOutput.put("producerBindingId", null);
            startOutput.put("ports", Map.of("success", Map.of("phase", "DIRECT", "contractId", "port:5:start:7:success")));
            Map<String, Object> endOutput = new TreeMap<>(); endOutput.put("executionOutputContractId", "exec:3:end");
            endOutput.put("producerBindingId", null); endOutput.put("ports", Map.of());
            Map<String, Object> expected = new TreeMap<>();
            expected.put("owner", owner); expected.put("authoringDigest", AUTHOR); expected.put("startMode", "EMPTY"); expected.put("startNodeKey", "start");
            expected.put("contracts", states); expected.put("nodeExecutionInputs", fixture.inputs);
            expected.put("nodeOutputs", Map.of("start", startOutput, "end", endOutput));
            expected.put("edgeArrivals", Map.of("e", Map.of("sourceNodeKey", "start", "sourcePort", "success", "targetNodeKey", "end",
                    "sourceContractId", "port:5:start:7:success", "arrivalContractId", "arrival:1:e")));
            expected.put("loops", Map.of()); expected.put("sources", Map.of("sourceFacts", Map.of(), "producerBindings", Map.of(), "reducerBindings", Map.of()));
            if (includeVersions) {
                var fact = new WorkflowDataContractSources.Envelope("start", WorkflowDataContractSources.EnvelopeVersion.FORM_RESULT_V1);
                Map<String, Object> expectedFact = Map.of("kind", "WORKFLOW_ENVELOPE", "nodeKey", "start", "envelopeVersion", "FORM_RESULT_V1");
                String factId = independentDigest(expectedFact);
                fixture.sources = new WorkflowDataContractSources.Catalog(Map.of(factId, fact), Map.of(), Map.of());
                Map<String, Object> catalog = Map.of("sourceFacts", Map.of(factId, expectedFact), "producerBindings", Map.of(), "reducerBindings", Map.of());
                expected.put("sources", catalog);
                var shape = new WorkflowValueShape.ObjectShape(false, NORMAL, List.of(factId), Map.of("x", new WorkflowValueShape.Property(true,
                        new WorkflowValueShape.Scalar(WorkflowDataType.NUMBER, false, NORMAL, List.of()))));
                Map<String, Object> protection = Map.of("classification", "NORMAL", "exposable", true, "writable", true);
                Map<String, Object> field = new TreeMap<>();
                field.put("path", "x"); field.put("type", "NUMBER"); field.put("elementType", null); field.put("required", true);
                field.put("nullable", false); field.put("classification", "NORMAL"); field.put("exposable", true); field.put("writable", true);
                Map<String, Object> operation = new TreeMap<>();
                operation.put("kind", "PASSTHROUGH"); operation.put("inputContractIds", List.of()); operation.put("sourceFactIds", List.of());
                operation.put("mappingEdgeKey", null); operation.put("directMappingSemantics", null);
                for (String key : List.of("in:5:start", "exec:5:start")) {
                    Map<String, Object> version = Map.of("derivationVersion", "WORKFLOW_DATAFLOW_V1", "authoringDigest", AUTHOR, "contractKey", key,
                            "shape", Map.of("kind", "OBJECT", "nullable", false, "protection", protection, "sourceFactIds", List.of(factId), "properties",
                                    Map.of("x", Map.of("required", true, "shape", Map.of("kind", "SCALAR", "type", "NUMBER", "nullable", false, "protection", protection, "sourceFactIds", List.of())))),
                            "projection", List.of(field), "limits", Map.of("maxBytes", 32768, "maxDepth", 8, "maxEntries", 512, "maxStringBytes", 4096, "maxNumberChars", 128),
                            "originFacts", catalog, "derivation", operation);
                    var snapshot = new WorkflowDataContractSnapshot(new WorkflowDataContractSnapshot.VersionInput(AUTHOR, key, shape,
                            WorkflowDataLimits.startInput(), fixture.sources, new WorkflowDataContractDerivation(WorkflowDataContractDerivation.Kind.PASSTHROUGH,
                            List.of(), List.of(), null), null), HASHER);
                    assertThat(snapshot.contractVersion()).isEqualTo(independentDigest(version));
                    fixture.contracts.put(key, new Available(snapshot));
                    states.put(key, Map.of("versionInput", version, "contractVersion", independentDigest(version)));
                }
            }
            String prefix = "中\n\"\\";
            expected.put("sourceEdges", Map.of("e", Map.of("edgeKey", "e", "sourceNodeKey", "start", "sourcePort", "success", "targetNodeKey", "end",
                    "inputMapping", Map.of("padding", prefix))));
            int baseline = new tools.jackson.databind.json.JsonMapper().writeValueAsBytes(expected).length;
            String exact = prefix + "x".repeat(1048576 - baseline);
            fixture.edges.put("e", new WorkflowGraphEdge("e", "start", "success", "end", Map.of("padding", exact)));
            assertThat(fixture.build().contracts()).hasSize(6);
            fixture.edges.put("e", new WorkflowGraphEdge("e", "start", "success", "end", Map.of("padding", exact + "x")));
            assertThatThrownBy(fixture::build).isInstanceOf(WorkflowDataContractException.class)
                    .extracting("code").isEqualTo(WorkflowDataContractException.Code.WORKFLOW_DATA_CONTRACT_LIMIT);
        }
    }

    private static String independentDigest(Map<String, Object> value) throws Exception {
        byte[] bytes = tools.jackson.databind.json.JsonMapper.builder().enable(tools.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build()
                .writeValueAsBytes(value);
        return "sha256:" + java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    @Test
    void availableReduceUsesRealDeclaredBindingSharedWithAnotherSlotWithoutRecollectionOrExecution() {
        var root = new WorkflowValueShape.ObjectShape(false, NORMAL, List.of(), Map.of());
        var iteration = new WorkflowValueShape.ObjectShape(false, NORMAL, List.of(), Map.of("iterationNo", new WorkflowValueShape.Property(true,
                new WorkflowValueShape.Scalar(WorkflowDataType.NUMBER, false, NORMAL, List.of())), "nodeOutputs", new WorkflowValueShape.Property(true, root)));
        var declaration = new io.saasforge.workflow.core.runtime.WorkflowLoopReducerContract("sum", "v1", AUTHOR, root, iteration, WorkflowDataLimits.nativeMaximums());
        var declarations = new java.util.concurrent.atomic.AtomicInteger();
        var executions = new java.util.concurrent.atomic.AtomicInteger();
        io.saasforge.workflow.core.runtime.WorkflowLoopReducer reducer = new io.saasforge.workflow.core.runtime.WorkflowLoopReducer() {
            @Override public io.saasforge.workflow.core.runtime.WorkflowLoopReducerContract outputContract() {
                declarations.incrementAndGet(); return declaration;
            }
            @Override public Map<String, Object> reduce(io.saasforge.workflow.core.runtime.WorkflowLoopReduceContext context) {
                executions.incrementAndGet(); return Map.of();
            }
        };
        var binding = WorkflowDataContractSources.ReducerBinding.from(io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry
                .from(Map.of("sum", reducer)).findDeclared("sum").orElseThrow());
        String bindingId = WorkflowDataContractSources.reducerBindingId(binding, HASHER);
        var fact = new WorkflowDataContractSources.RegisteredProducer("start", null, bindingId,
                WorkflowDataContractSources.ClassificationNamespace.WORKFLOW, "NORMAL");
        String factId = WorkflowDataContractSources.factId(fact, HASHER);
        var sources = new WorkflowDataContractSources.Catalog(Map.of(factId, fact), Map.of(), Map.of(bindingId, binding));
        Fixture fixture = loopFixture(); fixture.sources = sources;
        var shape = new WorkflowValueShape.ObjectShape(false, NORMAL, List.of(factId), Map.of());
        for (String key : List.of("port:5:start:4:done", "exec:5:start")) fixture.contracts.put(key, new Available(new WorkflowDataContractSnapshot(
                new WorkflowDataContractSnapshot.VersionInput(AUTHOR, key, shape, WorkflowDataLimits.nativeMaximums(), sources,
                        new WorkflowDataContractDerivation(WorkflowDataContractDerivation.Kind.LOOP_REDUCE, List.of(), List.of(factId), null), null), HASHER)));
        fixture.loops.put("start", loop(WorkflowLoopOutputConfig.OutputStrategy.REDUCE, bindingId, null));
        String version = ((Available) fixture.build().contracts().get("port:5:start:4:done")).contract().contractVersion();
        assertThat(((Available) fixture.build().contracts().get("port:5:start:4:done")).contract().contractVersion()).isEqualTo(version);
        fixture.contracts.put("port:5:start:4:done", new Unavailable(UnavailableReason.LOOP_REDUCER_CONTRACT_UNAVAILABLE));
        fixture.loops.put("start", loop(WorkflowLoopOutputConfig.OutputStrategy.REDUCE, null, null));
        assertThat(fixture.build().sources().reducerBindings()).containsOnlyKeys(bindingId);
        assertThat(declarations).hasValue(1); assertThat(executions).hasValue(0);
    }

    private static Fixture loopFixture() {
        Fixture fixture = new Fixture();
        fixture.edges.clear(); fixture.arrivals.clear(); fixture.contracts.remove("port:5:start:7:success"); fixture.contracts.remove("arrival:1:e");
        fixture.contracts.put("in:3:end", available("in:3:end"));
        Map<String, Port> ports = new TreeMap<>();
        for (String port : List.of("body", "done", "extra")) {
            String slot = WorkflowDataContractSlots.port("start", port);
            ports.put(port, new Port(port.equals("done") ? Phase.POST_AGGREGATION : Phase.PRE_AGGREGATION, slot));
            WorkflowGraphEdge edge = new WorkflowGraphEdge(port, "start", port, "end", Map.of());
            fixture.edges.put(port, edge);
            fixture.arrivals.put(port, new EdgeArrival("start", port, "end", slot, WorkflowDataContractSlots.arrival(port)));
            fixture.contracts.put(slot, available(slot));
            fixture.contracts.put(WorkflowDataContractSlots.arrival(port), available(WorkflowDataContractSlots.arrival(port), slot));
        }
        fixture.outputs.put("start", new NodeOutput("exec:5:start", null, ports));
        return fixture;
    }

    private static Available available(String key, WorkflowValueShape.ObjectShape shape, String... references) {
        return new Available(new WorkflowDataContractSnapshot(new WorkflowDataContractSnapshot.VersionInput(AUTHOR, key,
                shape, WorkflowDataLimits.startInput(), EMPTY, new WorkflowDataContractDerivation(
                WorkflowDataContractDerivation.Kind.PASSTHROUGH, List.of(references), List.of(), null), null), HASHER));
    }

    // Deliberately local metadata, not a fabricated START/type/topology proof: B supplies those later.
    private static final class Fixture {
        private final WorkflowGraphEdge edge = new WorkflowGraphEdge("e", "start", "success", "end", Map.of());
        private final Map<String, State> contracts = new TreeMap<>();
        private final Map<String, String> inputs = new TreeMap<>(Map.of("start", "in:5:start", "end", "in:3:end"));
        private final Map<String, NodeOutput> outputs = new TreeMap<>(Map.of("start", new NodeOutput("exec:5:start", null,
                Map.of("success", new Port(Phase.DIRECT, "port:5:start:7:success"))), "end", new NodeOutput("exec:3:end", null, Map.of())));
        private final Map<String, EdgeArrival> arrivals = new TreeMap<>(Map.of("e", new EdgeArrival("start", "success", "end", "port:5:start:7:success", "arrival:1:e")));
        private final Map<String, WorkflowGraphEdge> edges = new TreeMap<>(Map.of("e", edge));
        private final Map<String, WorkflowGraphDataContractIndex.Loop> loops = new TreeMap<>();
        private WorkflowDataContractSources.Catalog sources = EMPTY;
        private Fixture() {
            contracts.put("in:5:start", available("in:5:start"));
            contracts.put("exec:5:start", available("exec:5:start", "in:5:start"));
            contracts.put("port:5:start:7:success", available("port:5:start:7:success", "in:5:start"));
            contracts.put("arrival:1:e", available("arrival:1:e", "port:5:start:7:success"));
            contracts.put("in:3:end", available("in:3:end", "arrival:1:e"));
            contracts.put("exec:3:end", new Unavailable(UnavailableReason.NO_OUTPUT));
        }
        private WorkflowGraphDataContractIndex build() {
            return build(OWNER);
        }
        private WorkflowGraphDataContractIndex build(WorkflowDataContractOwner owner) {
            return new WorkflowGraphDataContractIndex(owner, AUTHOR, WorkflowStartInputContractAttestor.Mode.EMPTY, "start",
                    contracts, inputs, outputs, arrivals, loops, sources, edges);
        }
    }
    @Test
    void slotIdsUseUtf8ByteLengthsAndPreserveGraphKeysWithoutPathGrammar() {
        assertThat(WorkflowDataContractSlots.port("loop", "done")).isEqualTo("port:4:loop:4:done");
        assertThat(WorkflowDataContractSlots.input("客户")).isEqualTo("in:6:客户");
        assertThat(WorkflowDataContractSlots.execution("🙂")).isEqualTo("exec:4:🙂");
        assertThat(WorkflowDataContractSlots.arrival(" a:b ")).isEqualTo("arrival:5: a:b ");
        assertThat(WorkflowDataContractSlots.port("a:b", "c")).isNotEqualTo(WorkflowDataContractSlots.port("a", "b:c"));
        for (String id : List.of("in:6:客户", "exec:4:🙂", "arrival:5: a:b ", "port:3:a:b:1:c")) {
            WorkflowDataContractSlots.requireId(id);
        }
    }

    @Test
    void malformedSlotIdsCannotAliasCanonicalSlots() {
        for (String id : new String[]{null, "", "in:0:", "in:01:a", "in:2:客户", "in:1:aextra", "input:1:a",
                "port:1:a", "port:1:a:1:bextra", "in:-1:a", "in:999999999999999:a", "in:3:🙂", "in:1:\ud800"}) {
            assertThatThrownBy(() -> WorkflowDataContractSlots.requireId(id)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> WorkflowDataContractSlots.input(" ")).isInstanceOf(IllegalArgumentException.class);
    }
}
