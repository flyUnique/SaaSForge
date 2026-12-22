package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.graph.WorkflowDataContractSources.Budget;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.Catalog;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

import static io.saasforge.workflow.core.graph.WorkflowDataContractSources.invalid;
import static io.saasforge.workflow.core.graph.WorkflowDataContractSources.limit;
import static io.saasforge.workflow.core.graph.WorkflowDataContractSources.require;
import static io.saasforge.workflow.core.graph.WorkflowDataContractSources.requireDigest;
import static io.saasforge.workflow.core.graph.WorkflowDataContractSources.requireKey;
import static io.saasforge.workflow.core.graph.WorkflowDataContractSources.sorted;

/** Checked finite metadata. Actual graph/type derivations and execution authority live elsewhere. */
public final class WorkflowGraphDataContractIndex {
    public sealed interface State permits Available, Unavailable { }
    public record Available(WorkflowDataContractSnapshot contract) implements State {
        public Available { require(contract); }
    }
    public record Unavailable(UnavailableReason reason) implements State {
        public Unavailable { require(reason); }
    }
    public enum UnavailableReason {
        NO_OUTPUT, SOURCE_CONTRACT_UNAVAILABLE, PROVIDER_MISSING, PROVIDER_AMBIGUOUS, PROVIDER_FAILED,
        SHAPE_UNREPRESENTABLE, LOOP_CARRY_NOT_INVARIANT, LOOP_NESTING_UNSUPPORTED,
        LOOP_COLLECT_BODY_SHAPE_MISMATCH, LOOP_REDUCER_CONTRACT_UNAVAILABLE, LIMIT_EXCEEDED
    }
    public enum Phase { DIRECT, PRE_AGGREGATION, POST_AGGREGATION }
    public record Port(Phase phase, String contractId) {
        public Port { require(phase); WorkflowDataContractSlots.requireId(contractId); }
    }
    public record NodeOutput(String executionOutputContractId, String producerBindingId, Map<String, Port> ports) {
        public NodeOutput {
            WorkflowDataContractSlots.requireId(executionOutputContractId);
            if (producerBindingId != null) requireDigest(producerBindingId);
            require(ports);
            if (ports.size() > 512) throw limit();
            ports = copyKeys(ports);
        }
    }
    public record EdgeArrival(String sourceNodeKey, String sourcePort, String targetNodeKey,
                              String sourceContractId, String arrivalContractId) {
        public EdgeArrival {
            requireKey(sourceNodeKey); requireKey(sourcePort); requireKey(targetNodeKey);
            WorkflowDataContractSlots.requireId(sourceContractId); WorkflowDataContractSlots.requireId(arrivalContractId);
        }
    }
    public record Loop(WorkflowLoopOutputConfig.OutputStrategy strategy, String carryContractId,
                       String bodyContractId, String doneContractId, List<String> bodyOutputContractIds,
                       List<String> backedgeKeys, String reducerBindingId, int maxIterations, Integer maxCollectedNodeOutputs) {
        public Loop {
            require(strategy);
            WorkflowDataContractSlots.requireId(carryContractId); WorkflowDataContractSlots.requireId(bodyContractId);
            WorkflowDataContractSlots.requireId(doneContractId);
            bodyOutputContractIds = copyReferences(bodyOutputContractIds, true);
            backedgeKeys = copyReferences(backedgeKeys, false);
            if (reducerBindingId != null) requireDigest(reducerBindingId);
            if (maxIterations < 1) throw invalid();
            if (maxCollectedNodeOutputs != null && (maxCollectedNodeOutputs < 1 || maxCollectedNodeOutputs > 512)) throw invalid();
        }
    }

    private final WorkflowDataContractOwner owner;
    private final String authoringDigest;
    private final WorkflowStartInputContractAttestor.Mode startMode;
    private final String startNodeKey;
    private final Map<String, State> contracts;
    private final Map<String, String> nodeExecutionInputs;
    private final Map<String, NodeOutput> nodeOutputs;
    private final Map<String, EdgeArrival> edgeArrivals;
    private final Map<String, Loop> loops;
    private final Catalog sources;
    private final Map<String, WorkflowGraphEdge> sourceEdges;

    WorkflowGraphDataContractIndex(WorkflowDataContractOwner owner, String authoringDigest,
            WorkflowStartInputContractAttestor.Mode startMode, String startNodeKey, Map<String, State> contracts,
            Map<String, String> nodeExecutionInputs, Map<String, NodeOutput> nodeOutputs,
            Map<String, EdgeArrival> edgeArrivals, Map<String, Loop> loops, Catalog sources,
            Map<String, WorkflowGraphEdge> sourceEdges) {
        require(owner); requireDigest(authoringDigest); require(startMode); requireKey(startNodeKey);
        require(contracts); require(nodeExecutionInputs); require(nodeOutputs); require(edgeArrivals);
        require(loops); require(sources); require(sourceEdges);
        if (nodeExecutionInputs.size() > 256 || nodeOutputs.size() > 256 || loops.size() > 256
                || edgeArrivals.size() > 512 || sourceEdges.size() > 512 || contracts.size() > 1536) throw limit();
        this.owner = owner;
        this.authoringDigest = authoringDigest;
        this.startMode = startMode;
        this.startNodeKey = startNodeKey;
        this.contracts = copyKeys(contracts);
        this.nodeExecutionInputs = copyKeys(nodeExecutionInputs);
        this.nodeOutputs = copyKeys(nodeOutputs);
        this.edgeArrivals = copyKeys(edgeArrivals);
        this.loops = copyKeys(loops);
        this.sources = sources;
        this.sourceEdges = copyKeys(sourceEdges);
        checkSlots();
        checkSourcesAndSnapshots();
        loops.forEach(this::checkLoop);
        checkByteBudget();
    }

    public WorkflowDataContractOwner owner() { return owner; }
    public String authoringDigest() { return authoringDigest; }
    public WorkflowStartInputContractAttestor.Mode startMode() { return startMode; }
    public String startNodeKey() { return startNodeKey; }
    public Map<String, State> contracts() { return contracts; }
    public Map<String, String> nodeExecutionInputs() { return nodeExecutionInputs; }
    public Map<String, NodeOutput> nodeOutputs() { return nodeOutputs; }
    public Map<String, EdgeArrival> edgeArrivals() { return edgeArrivals; }
    public Map<String, Loop> loops() { return loops; }
    public Catalog sources() { return sources; }

    public WorkflowResolvedEdgeContracts requireEdge(WorkflowDataContractOwner requestedOwner, String digest, WorkflowGraphEdge edge) {
        if (!owner.equals(requestedOwner) || !authoringDigest.equals(digest) || edge == null
                || !edge.equals(sourceEdges.get(edge.edgeKey()))) throw invalid();
        State source = contracts.get(WorkflowDataContractSlots.port(edge.sourceNodeKey(), edge.sourcePort()));
        State target = contracts.get(WorkflowDataContractSlots.arrival(edge.edgeKey()));
        if (!(source instanceof Available from) || !(target instanceof Available arrival)) throw new WorkflowDataSchemaUnavailableException();
        return new WorkflowResolvedEdgeContracts(owner, digest, edge, from.contract(), arrival.contract());
    }

    private void checkSlots() {
        if (!nodeExecutionInputs.keySet().equals(nodeOutputs.keySet()) || !nodeOutputs.containsKey(startNodeKey)
                || !nodeOutputs.keySet().containsAll(loops.keySet()) || !edgeArrivals.keySet().equals(sourceEdges.keySet())) throw invalid();
        Set<String> expected = new TreeSet<>();
        nodeExecutionInputs.forEach((node, id) -> {
            if (!id.equals(WorkflowDataContractSlots.input(node))) throw invalid();
            expected.add(id);
        });
        Map<String, Set<String>> actualPorts = new TreeMap<>();
        sourceEdges.forEach((key, edge) -> {
            if (!key.equals(edge.edgeKey()) || !nodeOutputs.containsKey(edge.sourceNodeKey()) || !nodeOutputs.containsKey(edge.targetNodeKey())) throw invalid();
            requireKey(edge.sourceNodeKey()); requireKey(edge.sourcePort()); requireKey(edge.targetNodeKey());
            String sourceId = WorkflowDataContractSlots.port(edge.sourceNodeKey(), edge.sourcePort());
            String arrivalId = WorkflowDataContractSlots.arrival(key);
            if (!edgeArrivals.get(key).equals(new EdgeArrival(edge.sourceNodeKey(), edge.sourcePort(), edge.targetNodeKey(), sourceId, arrivalId))) throw invalid();
            actualPorts.computeIfAbsent(edge.sourceNodeKey(), ignored -> new TreeSet<>()).add(edge.sourcePort());
            expected.add(arrivalId);
        });
        nodeOutputs.forEach((node, output) -> {
            if (!output.executionOutputContractId().equals(WorkflowDataContractSlots.execution(node))
                    || !output.ports().keySet().equals(actualPorts.getOrDefault(node, Set.of()))) throw invalid();
            expected.add(output.executionOutputContractId());
            output.ports().forEach((port, value) -> {
                Phase expectedPhase = !loops.containsKey(node) ? Phase.DIRECT
                        : "done".equals(port) ? Phase.POST_AGGREGATION : Phase.PRE_AGGREGATION;
                if (value.phase() != expectedPhase || !value.contractId().equals(WorkflowDataContractSlots.port(node, port))) throw invalid();
                expected.add(value.contractId());
            });
        });
        if (!contracts.keySet().equals(expected)) throw invalid();
    }

    private void checkSourcesAndSnapshots() {
        Map<String, WorkflowDataContractSources.Fact> facts = new TreeMap<>();
        Map<String, WorkflowDataContractSources.ProducerBinding> producers = new TreeMap<>();
        Map<String, WorkflowDataContractSources.ReducerBinding> reducers = new TreeMap<>();
        int positions = 0;
        for (Map.Entry<String, State> entry : contracts.entrySet()) {
            if (!(entry.getValue() instanceof Available available)) continue;
            WorkflowDataContractSnapshot snapshot = available.contract();
            if (!snapshot.contractKey().equals(entry.getKey()) || !authoringDigest.equals(snapshot.versionInput().authoringDigest())
                    || !contracts.keySet().containsAll(snapshot.derivation().inputContractIds())) throw invalid();
            positions = countPositions(snapshot.shape(), positions);
            Catalog catalog = snapshot.versionInput().originSources();
            facts.putAll(catalog.sourceFacts()); producers.putAll(catalog.producerBindings()); reducers.putAll(catalog.reducerBindings());
            if (facts.size() > 1024) throw limit();
        }
        if (!sources.sourceFacts().equals(facts) || !sources.producerBindings().equals(producers) || !sources.reducerBindings().equals(reducers)) throw invalid();
        for (WorkflowDataContractSources.Fact fact : facts.values()) if (!nodeOutputs.containsKey(fact.nodeKey())) throw invalid();
        nodeOutputs.forEach((node, output) -> {
            String binding = output.producerBindingId();
            if (binding != null && (!producers.containsKey(binding) || facts.values().stream().noneMatch(fact ->
                    fact instanceof WorkflowDataContractSources.RegisteredProducer producer && node.equals(producer.nodeKey())
                            && binding.equals(producer.producerBindingId())))) throw invalid();
        });
        for (WorkflowDataContractSources.ProducerBinding producer : producers.values()) {
            if (!owner.appId().equals(producer.appId()) || producer.tenantId() != null && !producer.tenantId().equals(owner.tenantId())) throw invalid();
        }
    }

    private static int countPositions(WorkflowValueShape shape, int count) {
        if (++count > 4096) throw limit();
        switch (shape) {
            case WorkflowValueShape.Scalar ignored -> { }
            case WorkflowValueShape.ObjectShape object -> {
                for (WorkflowValueShape.Property property : object.properties().values()) count = countPositions(property.shape(), count);
            }
            case WorkflowValueShape.ListShape list -> count = countPositions(list.items(), count);
        }
        return count;
    }

    private void checkLoop(String node, Loop loop) {
        if (!WorkflowDataContractSlots.input(node).equals(loop.carryContractId())
                || !WorkflowDataContractSlots.port(node, "body").equals(loop.bodyContractId())
                || !WorkflowDataContractSlots.port(node, "done").equals(loop.doneContractId())
                || !contracts.containsKey(loop.bodyContractId()) || !contracts.containsKey(loop.doneContractId())
                || !contracts.keySet().containsAll(loop.bodyOutputContractIds())
                || !sourceEdges.keySet().containsAll(loop.backedgeKeys())) throw invalid();
        for (String edge : loop.backedgeKeys()) if (!node.equals(sourceEdges.get(edge).targetNodeKey())) throw invalid();
        State done = contracts.get(loop.doneContractId());
        if (done instanceof Unavailable) {
            if (loop.maxCollectedNodeOutputs() != null || loop.reducerBindingId() != null) throw invalid();
            return;
        }
        switch (loop.strategy()) {
            case LAST -> {
                if (loop.maxCollectedNodeOutputs() != null || loop.reducerBindingId() != null) throw invalid();
            }
            case REDUCE -> {
                if (loop.maxCollectedNodeOutputs() != null || loop.reducerBindingId() == null
                        || !sources.reducerBindings().containsKey(loop.reducerBindingId())) throw invalid();
            }
            case COLLECT -> {
                if (loop.maxCollectedNodeOutputs() == null || loop.reducerBindingId() != null) throw invalid();
                var iterations = ((Available) done).contract().shape().properties().get("iterations");
                if (iterations == null || !(iterations.shape() instanceof WorkflowValueShape.ListShape list)
                        || !(list.items() instanceof WorkflowValueShape.ObjectShape item)) throw invalid();
                var nodeOutputs = item.properties().get("nodeOutputs");
                if (nodeOutputs == null || !(nodeOutputs.shape() instanceof WorkflowValueShape.ListShape outputs)
                        || outputs.maxItems() != loop.maxCollectedNodeOutputs()) throw invalid();
            }
        }
    }

    // Private budget value, not a wire format. Walk typed values before materializing any aggregate tree.
    private void checkByteBudget() {
        Budget budget = new Budget();
        budget.object(11, () -> {
            Map<String, Object> ownerValue = new TreeMap<>();
            ownerValue.put("appId", owner.appId().toString()); ownerValue.put("tenantId", decimal(owner.tenantId()));
            ownerValue.put("flowCode", owner.flowCode()); ownerValue.put("templateVersion", owner.templateVersion());
            ownerValue.put("templateId", decimal(owner.templateId()));
            budget.member("owner", ownerValue); budget.member("authoringDigest", authoringDigest);
            budget.member("startMode", startMode.name()); budget.member("startNodeKey", startNodeKey);
            budget.value("contracts"); budget.add(1);
            budget.object(contracts.size(), () -> contracts.forEach((key, state) -> {
                budget.value(key); budget.add(1);
                if (state instanceof Available available) {
                    budget.object(2, () -> {
                        budget.value("versionInput"); budget.add(1);
                        budgetVersion(budget, available.contract());
                        budget.member("contractVersion", available.contract().contractVersion());
                    });
                } else budget.value(Map.of("reason", ((Unavailable) state).reason().name()));
            }));
            budget.member("nodeExecutionInputs", nodeExecutionInputs);
            budgetMap(budget, "nodeOutputs", nodeOutputs, output -> {
                Map<String, Object> value = new TreeMap<>();
                value.put("executionOutputContractId", output.executionOutputContractId()); value.put("producerBindingId", output.producerBindingId());
                Map<String, Object> ports = new TreeMap<>();
                output.ports().forEach((port, data) -> ports.put(port, Map.of("phase", data.phase().name(), "contractId", data.contractId())));
                value.put("ports", ports); return value;
            });
            budgetMap(budget, "edgeArrivals", edgeArrivals, edge -> Map.of("sourceNodeKey", edge.sourceNodeKey(), "sourcePort", edge.sourcePort(),
                    "targetNodeKey", edge.targetNodeKey(), "sourceContractId", edge.sourceContractId(), "arrivalContractId", edge.arrivalContractId()));
            budgetMap(budget, "loops", loops, loop -> {
                Map<String, Object> value = new TreeMap<>();
                value.put("strategy", loop.strategy().name()); value.put("carryContractId", loop.carryContractId());
                value.put("bodyContractId", loop.bodyContractId()); value.put("doneContractId", loop.doneContractId());
                value.put("bodyOutputContractIds", loop.bodyOutputContractIds()); value.put("backedgeKeys", loop.backedgeKeys());
                value.put("reducerBindingId", loop.reducerBindingId()); value.put("maxIterations", loop.maxIterations());
                value.put("maxCollectedNodeOutputs", loop.maxCollectedNodeOutputs()); return value;
            });
            budget.member("sources", sources);
            budgetMap(budget, "sourceEdges", sourceEdges, edge -> Map.of("edgeKey", edge.edgeKey(), "sourceNodeKey", edge.sourceNodeKey(),
                    "sourcePort", edge.sourcePort(), "targetNodeKey", edge.targetNodeKey(), "inputMapping", edge.inputMapping()));
        });
    }

    private static <T> void budgetMap(Budget budget, String key, Map<String, T> map, Function<T, Object> value) {
        budget.value(key); budget.add(1);
        budget.object(map.size(), () -> map.forEach((id, item) -> budget.member(id, value.apply(item))));
    }

    private static void budgetVersion(Budget budget, WorkflowDataContractSnapshot snapshot) {
        var input = snapshot.versionInput();
        budget.object(8, () -> {
            budget.member("derivationVersion", "WORKFLOW_DATAFLOW_V1"); budget.member("authoringDigest", input.authoringDigest());
            budget.member("contractKey", input.contractKey()); budget.member("shape", input.shape());
            budget.member("limits", input.limits()); budget.member("originFacts", input.originSources());
            budget.value("projection"); budget.add(1);
            List<WorkflowDataField> fields = snapshot.schema().fields();
            budget.add(2L + Math.max(0, fields.size() - 1));
            for (WorkflowDataField field : fields) budget.object(8, () -> {
                budget.member("path", field.path()); budget.member("type", field.type().name());
                budget.member("elementType", field.elementType() == null ? null : field.elementType().name());
                budget.member("required", field.required()); budget.member("nullable", field.nullable());
                budget.member("classification", field.classification().name()); budget.member("exposable", field.exposable());
                budget.member("writable", field.writable());
            });
            budget.value("derivation"); budget.add(1);
            budget.object(5, () -> {
                budget.member("kind", input.derivation().kind().name()); budget.member("inputContractIds", input.derivation().inputContractIds());
                budget.member("sourceFactIds", input.derivation().sourceFactIds()); budget.member("mappingEdgeKey", input.derivation().mappingEdgeKey());
                budget.member("directMappingSemantics", input.directMappingSemantics());
            });
        });
    }

    private static String decimal(Long id) { return id == null ? null : id.toString(); }

    private static <T> Map<String, T> copyKeys(Map<String, T> map) {
        map.forEach((key, value) -> { requireKey(key); require(value); });
        return sorted(map);
    }

    private static List<String> copyReferences(List<String> values, boolean slots) {
        require(values);
        if (values.size() > 512) throw limit();
        Set<String> unique = new TreeSet<>();
        for (String value : values) {
            if (slots) WorkflowDataContractSlots.requireId(value); else requireKey(value);
            if (!unique.add(value)) throw invalid();
        }
        return List.copyOf(unique);
    }
}
