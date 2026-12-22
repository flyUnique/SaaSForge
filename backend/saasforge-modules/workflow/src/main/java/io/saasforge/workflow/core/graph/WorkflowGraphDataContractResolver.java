package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.graph.WorkflowDataContractDerivation.Kind;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.Catalog;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.Fact;
import io.saasforge.workflow.core.graph.WorkflowDataContractTransfer.OutputResolution;
import io.saasforge.workflow.core.graph.WorkflowDataContractTransfer.StartSeed;
import io.saasforge.workflow.core.graph.WorkflowGraphDataContractIndex.UnavailableReason;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ListShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.port.graph.WorkflowNodeOutputContractProvider;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static io.saasforge.workflow.core.graph.WorkflowDataContractSlots.input;
import static io.saasforge.workflow.core.graph.WorkflowLoopContractDerivation.NORMAL;
import static io.saasforge.workflow.core.graph.WorkflowLoopContractDerivation.object;
import static io.saasforge.workflow.core.graph.WorkflowLoopContractDerivation.required;
import static io.saasforge.workflow.core.graph.WorkflowLoopContractDerivation.scalar;

/** Dormant strict metadata analysis. No caller, release authority or runtime activation is installed here. */
public final class WorkflowGraphDataContractResolver {
    private final WorkflowGraphCompiler topology;
    private final WorkflowStartInputContractAttestor attestor;
    private final List<WorkflowNodeOutputContractProvider> providers;
    private final WorkflowLoopReducerRegistry reducers;
    private final WorkflowTemplateContentHasher hasher;

    public WorkflowGraphDataContractResolver(WorkflowGraphCompiler topology, WorkflowStartInputContractAttestor attestor,
            Collection<? extends WorkflowNodeOutputContractProvider> providers, WorkflowLoopReducerRegistry reducers,
            WorkflowTemplateContentHasher hasher) {
        this.topology = Objects.requireNonNull(topology, "topology must not be null");
        this.attestor = Objects.requireNonNull(attestor, "attestor must not be null");
        this.providers = List.copyOf(providers);
        this.reducers = Objects.requireNonNull(reducers, "reducers must not be null");
        this.hasher = Objects.requireNonNull(hasher, "hasher must not be null");
    }

    public WorkflowGraphDataContractIndex analyze(WorkflowTemplate immutableSnapshot) {
        WorkflowDataContractTransfer.admit(immutableSnapshot, hasher);
        CompiledWorkflowGraph graph = topology.compile(immutableSnapshot);
        return analyze(immutableSnapshot, graph, hasher.authoringDigest(immutableSnapshot));
    }

    public WorkflowAuthoringInputAnalysis analyzeAuthoringInputs(WorkflowTemplate immutableSnapshot) {
        WorkflowTemplate snapshot = Objects.requireNonNull(immutableSnapshot, "immutableSnapshot must not be null");
        Optional<WorkflowAuthoringGraphView> inspected = WorkflowAuthoringGraphSafety.inspect(snapshot, hasher);
        if (inspected.isEmpty()) {
            return invalidStructure(snapshot);
        }
        WorkflowAuthoringGraphView view = inspected.get();
        Set<String> nativeConditionKeys = nativeConditionKeys(view);
        if (nativeConditionKeys.isEmpty()) {
            return new WorkflowAuthoringInputAnalysis(view.owner(), view.authoringDigest(), Map.of());
        }
        try {
            WorkflowGraphDataContractIndex full = analyze(snapshot, topology.compile(snapshot), view.authoringDigest());
            return fromFullIndex(view, nativeConditionKeys, full);
        } catch (RuntimeException exception) {
            return new AuthoringPartial(snapshot, view).analyze(nativeConditionKeys);
        }
    }

    WorkflowGraphDataContractIndex analyze(WorkflowTemplate snapshot, CompiledWorkflowGraph graph, String authoringDigest) {
        WorkflowDataContractTransfer.requireAgreement(snapshot, graph, authoringDigest, hasher);
        return WorkflowDataContractTransfer.derive(snapshot, graph, new LiveSources(snapshot), hasher);
    }

    private WorkflowAuthoringInputAnalysis invalidStructure(WorkflowTemplate snapshot) {
        Map<String, WorkflowAuthoringInputAnalysis.Input> inputs = new TreeMap<>();
        for (String nodeKey : WorkflowAuthoringGraphSafety.uniquelyIdentifiableNativeConditionKeys(snapshot)) {
            inputs.put(nodeKey, new WorkflowAuthoringInputAnalysis.Unavailable(
                    WorkflowAuthoringInputAnalysis.UnavailableReason.INVALID_STRUCTURE
            ));
        }
        return new WorkflowAuthoringInputAnalysis(
                WorkflowDataContractOwner.from(snapshot),
                safeDigest(snapshot),
                inputs
        );
    }

    private String safeDigest(WorkflowTemplate snapshot) {
        try {
            return hasher.authoringDigest(snapshot);
        } catch (RuntimeException exception) {
            return "sha256:" + "0".repeat(64);
        }
    }

    private Set<String> nativeConditionKeys(WorkflowAuthoringGraphView view) {
        Set<String> keys = new TreeSet<>();
        for (WorkflowNodeTemplate node : view.nodesByKey().values()) {
            if (WorkflowAuthoringGraphSafety.isNativeCondition(node)) {
                keys.add(node.nodeKey());
            }
        }
        return Set.copyOf(keys);
    }

    private WorkflowAuthoringInputAnalysis fromFullIndex(
            WorkflowAuthoringGraphView view,
            Set<String> nativeConditionKeys,
            WorkflowGraphDataContractIndex full
    ) {
        if (!view.owner().equals(full.owner()) || !view.authoringDigest().equals(full.authoringDigest())) {
            throw WorkflowDataContractSources.invalid();
        }
        Map<String, WorkflowAuthoringInputAnalysis.Input> inputs = new TreeMap<>();
        for (String nodeKey : nativeConditionKeys) {
            WorkflowGraphDataContractIndex.State state = full.contracts().get(input(nodeKey));
            if (state instanceof WorkflowGraphDataContractIndex.Available available) {
                inputs.put(nodeKey, new WorkflowAuthoringInputAnalysis.Available(available.contract()));
            } else {
                inputs.put(nodeKey, new WorkflowAuthoringInputAnalysis.Unavailable(
                        WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY
                ));
            }
        }
        return new WorkflowAuthoringInputAnalysis(view.owner(), view.authoringDigest(), inputs);
    }

    private OutputResolution resolveOutput(WorkflowNodeDataContractRequest request) {
        WorkflowNodeOutputContract selected = null;
        int matches = 0;
        boolean failed = false;
        for (WorkflowNodeOutputContractProvider provider : providers) {
            try {
                Optional<WorkflowNodeOutputContract> response = provider.resolve(request);
                if (response == null) {
                    failed = true;
                } else if (response.isPresent()) {
                    matches++;
                    selected = response.get();
                }
            } catch (RuntimeException exception) {
                // Query the remaining providers as well; failure poisons even an ambiguous selection.
                failed = true;
            }
        }
        if (failed) {
            return new OutputResolution(null, UnavailableReason.PROVIDER_FAILED);
        }
        if (matches > 1) {
            return new OutputResolution(null, UnavailableReason.PROVIDER_AMBIGUOUS);
        }
        if (selected == null) {
            return new OutputResolution(null, UnavailableReason.PROVIDER_MISSING);
        }
        return new OutputResolution(selected, null);
    }

    // This entire object (including both positive and negative memos) belongs to exactly one operation.
    private final class LiveSources implements WorkflowDataContractTransfer.SourceAccess {
        private final WorkflowTemplate snapshot;
        private final Map<WorkflowNodeDataContractRequest, OutputResolution> outputs = new HashMap<>();
        private final Map<String, Optional<WorkflowDataContractSources.ReducerBinding>> declarations = new HashMap<>();

        private LiveSources(WorkflowTemplate snapshot) { this.snapshot = snapshot; }

        @Override
        public StartSeed start() {
            var actual = attestor.attest(snapshot);
            return new StartSeed(actual.owner(), actual.mode(), actual.sourceFact(), actual.sourceFactId(), actual.shape(), actual.limits());
        }

        @Override
        public OutputResolution output(WorkflowNodeDataContractRequest request) {
            return outputs.computeIfAbsent(request, this::resolveOutput);
        }

        private OutputResolution resolveOutput(WorkflowNodeDataContractRequest request) {
            return WorkflowGraphDataContractResolver.this.resolveOutput(request);
        }

        @Override
        public Optional<WorkflowDataContractSources.ReducerBinding> reducer(String loopNodeKey) {
            WorkflowNodeTemplate node = snapshot.nodes().stream().filter(candidate -> candidate.nodeKey().equals(loopNodeKey))
                    .findFirst().orElseThrow(WorkflowDataContractSources::invalid);
            String key = WorkflowLoopOutputConfig.reducerKey(node);
            if (node.nodeType() != WorkflowNodeType.LOOP || key == null) throw WorkflowDataContractSources.invalid();
            return declarations.computeIfAbsent(key, requested -> {
                var entry = reducers.findDeclared(requested);
                if (entry == null) throw WorkflowDataContractSources.invalid();
                return entry.map(WorkflowDataContractSources.ReducerBinding::from);
            });
        }
    }

    private final class AuthoringPartial {
        private final WorkflowTemplate snapshot;
        private final WorkflowAuthoringGraphView view;
        private final Set<String> reachableWithoutLoopExpansion;
        private final Set<String> reachableWithLoopExpansion;
        private final Map<String, Demand> slots = new HashMap<>();
        private final Map<WorkflowNodeDataContractRequest, OutputResolution> resolvedOutputs = new HashMap<>();

        private AuthoringPartial(WorkflowTemplate snapshot, WorkflowAuthoringGraphView view) {
            this.snapshot = snapshot;
            this.view = view;
            this.reachableWithoutLoopExpansion = WorkflowAuthoringGraphSafety.reachableWithoutLoopExpansion(view);
            this.reachableWithLoopExpansion = WorkflowAuthoringGraphSafety.reachableWithLoopExpansion(view);
        }

        private WorkflowAuthoringInputAnalysis analyze(Set<String> nativeConditionKeys) {
            Map<String, WorkflowAuthoringInputAnalysis.Input> inputs = new TreeMap<>();
            for (String nodeKey : nativeConditionKeys) {
                WorkflowAuthoringInputAnalysis.UnavailableReason controlReason = controlReason(nodeKey);
                if (controlReason != null) {
                    inputs.put(nodeKey, new WorkflowAuthoringInputAnalysis.Unavailable(controlReason));
                    continue;
                }
                Demand input = input(nodeKey);
                if (input.available()) {
                    inputs.put(nodeKey, new WorkflowAuthoringInputAnalysis.Available(input.snapshot()));
                } else {
                    inputs.put(nodeKey, new WorkflowAuthoringInputAnalysis.Unavailable(input.reason()));
                }
            }
            return new WorkflowAuthoringInputAnalysis(view.owner(), view.authoringDigest(), inputs);
        }

        private WorkflowAuthoringInputAnalysis.UnavailableReason controlReason(String nodeKey) {
            if (reachableWithoutLoopExpansion.contains(nodeKey)) {
                return null;
            }
            if (reachableWithLoopExpansion.contains(nodeKey)) {
                return WorkflowAuthoringInputAnalysis.UnavailableReason.UNPROVED_LOOP;
            }
            return WorkflowAuthoringInputAnalysis.UnavailableReason.DISCONNECTED_INPUT;
        }

        private Demand input(String nodeKey) {
            String slot = WorkflowDataContractSlots.input(nodeKey);
            Demand cached = slots.get(slot);
            if (cached != null) {
                return cached;
            }
            Demand computed = computeInput(nodeKey);
            slots.put(slot, computed);
            return computed;
        }

        private Demand computeInput(String nodeKey) {
            WorkflowNodeTemplate node = view.nodesByKey().get(nodeKey);
            if (node == null) {
                return Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
            }
            if (node.nodeType() == WorkflowNodeType.START) {
                return startInput();
            }
            if (node.nodeType() == WorkflowNodeType.JOIN) {
                return join(node, WorkflowDataContractSlots.input(nodeKey));
            }
            List<WorkflowGraphEdge> incoming = view.incomingEdges(nodeKey);
            if (incoming.size() > 1 && node.nodeType() != WorkflowNodeType.LOOP) {
                return Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.AMBIGUOUS_INPUT);
            }
            if (incoming.size() != 1) {
                return Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
            }
            Demand arrival = arrival(incoming.getFirst());
            if (!arrival.available()) {
                return Demand.unavailable(arrival.reason());
            }
            return snapshot(WorkflowDataContractSlots.input(nodeKey), arrival.snapshot().shape(), arrival.snapshot().limits(),
                    arrival.snapshot().versionInput().originSources(), Kind.PASSTHROUGH,
                    List.of(arrival.snapshot().contractKey()), List.of(), null, null);
        }

        private Demand arrival(WorkflowGraphEdge edge) {
            String slot = WorkflowDataContractSlots.arrival(edge.edgeKey());
            Demand cached = slots.get(slot);
            if (cached != null) {
                return cached;
            }
            Demand computed = computeArrival(edge);
            slots.put(slot, computed);
            return computed;
        }

        private Demand computeArrival(WorkflowGraphEdge edge) {
            List<WorkflowInputMappingRules.AuthorEntry> mapping = null;
            if (!edge.inputMapping().isEmpty()) {
                try {
                    mapping = WorkflowInputMappingRules.parseAuthorEntries(edge.inputMapping());
                } catch (RuntimeException exception) {
                    return Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
                }
            }
            Demand source = port(edge.sourceNodeKey(), edge.sourcePort());
            if (!source.available()) {
                return Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
            }
            if (mapping == null) {
                return snapshot(WorkflowDataContractSlots.arrival(edge.edgeKey()), source.snapshot().shape(), source.snapshot().limits(),
                        source.snapshot().versionInput().originSources(), Kind.PASSTHROUGH,
                        List.of(source.snapshot().contractKey()), List.of(), null, null);
            }
            try {
                ObjectShape target = WorkflowInputMappingRules.aliasShape(source.snapshot().shape(), mapping);
                WorkflowInputMappingRules.compileSchemas(mapping, WorkflowInputMappingRules.tree(source.snapshot().shape(), target, mapping));
                return snapshot(WorkflowDataContractSlots.arrival(edge.edgeKey()), target, WorkflowDataLimits.nativeMaximums(),
                        source.snapshot().versionInput().originSources(), Kind.MAPPING,
                        List.of(source.snapshot().contractKey()), List.of(), edge.edgeKey(), edge.inputMapping());
            } catch (RuntimeException exception) {
                return Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
            }
        }

        private Demand port(String nodeKey, String portKey) {
            String slot = WorkflowDataContractSlots.port(nodeKey, portKey);
            Demand cached = slots.get(slot);
            if (cached != null) {
                return cached;
            }
            Demand computed = computePort(nodeKey, portKey);
            slots.put(slot, computed);
            return computed;
        }

        private Demand computePort(String nodeKey, String portKey) {
            WorkflowNodeTemplate node = view.nodesByKey().get(nodeKey);
            if (node == null) {
                return Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
            }
            return switch (node.nodeType()) {
                case START, CONDITION, FORK -> passFromInput(nodeKey, WorkflowDataContractSlots.port(nodeKey, portKey));
                case JOIN -> join(node, WorkflowDataContractSlots.port(nodeKey, portKey));
                case END -> Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
                case LOOP -> Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.UNPROVED_LOOP);
                default -> producer(node, portKey);
            };
        }

        private Demand passFromInput(String nodeKey, String slot) {
            Demand input = input(nodeKey);
            if (!input.available()) {
                return Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
            }
            return snapshot(slot, input.snapshot().shape(), input.snapshot().limits(),
                    input.snapshot().versionInput().originSources(), Kind.PASSTHROUGH,
                    List.of(input.snapshot().contractKey()), List.of(), null, null);
        }

        private Demand producer(WorkflowNodeTemplate node, String portKey) {
            if (!reachableWithoutLoopExpansion.contains(node.nodeKey())) {
                return Demand.unavailable(reachableWithLoopExpansion.contains(node.nodeKey())
                        ? WorkflowAuthoringInputAnalysis.UnavailableReason.UNPROVED_LOOP
                        : WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
            }
            var outputPorts = WorkflowAuthoringGraphSafety.ports(node.nodeKey(), view);
            WorkflowNodeDataContractRequest request = new WorkflowNodeDataContractRequest(
                    snapshot.appId(),
                    snapshot.tenantId(),
                    snapshot.flowCode(),
                    snapshot.version(),
                    node, outputPorts
            );
            OutputResolution response = resolvedOutputs.computeIfAbsent(request, WorkflowGraphDataContractResolver.this::resolveOutput);
            WorkflowNodeOutputContract contract = response.contract();
            if (contract == null || !WorkflowDataContractTransfer.matches(
                    contract,
                    request,
                    outputPorts
            ) || !contract.outputShapesByPort().containsKey(portKey)) {
                return Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
            }
            List<String> directFacts = contract.sources().sourceFacts().entrySet().stream()
                    .filter(entry -> entry.getValue() instanceof WorkflowDataContractSources.RegisteredProducer)
                    .map(Map.Entry::getKey)
                    .toList();
            return snapshot(WorkflowDataContractSlots.port(node.nodeKey(), portKey), contract.outputShapesByPort().get(portKey), contract.limits(),
                    contract.sources(), Kind.PRODUCER, List.of(), directFacts, null, null);
        }

        private Demand startInput() {
            try {
                var actual = attestor.attest(snapshot);
                var seed = new StartSeed(
                        actual.owner(),
                        actual.mode(),
                        actual.sourceFact(),
                        actual.sourceFactId(),
                        actual.shape(),
                        actual.limits()
                );
                if (!view.owner().equals(seed.owner()) || !view.startNodeKey().equals(seed.sourceFact().nodeKey())) {
                    return Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
                }
                Fact fact = new WorkflowDataContractSources.CallerInput(seed.sourceFact());
                Catalog catalog = new Catalog(Map.of(seed.sourceFactId(), fact), Map.of(), Map.of());
                return snapshot(WorkflowDataContractSlots.input(view.startNodeKey()), seed.shape(), seed.limits(), catalog, Kind.START,
                        List.of(), List.of(seed.sourceFactId()), null, null);
            } catch (RuntimeException exception) {
                return Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
            }
        }

        private Demand join(WorkflowNodeTemplate node, String slot) {
            try {
                int incoming = view.incomingEdges(node.nodeKey()).size();
                WorkflowJoinConfig.resolve(node, incoming);
                Fact fact = new WorkflowDataContractSources.Envelope(
                        node.nodeKey(),
                        WorkflowDataContractSources.EnvelopeVersion.JOIN_SUMMARY_V1
                );
                String factId = WorkflowDataContractSources.factId(fact, hasher);
                List<String> ids = List.of(factId);
                ListShape strings = new ListShape(false, NORMAL, ids, 0, incoming,
                        scalar(WorkflowDataType.STRING, ids));
                ObjectShape shape = object(ids, Map.of(
                        "arrivedEdges", required(strings),
                        "joinMode", required(new Scalar(WorkflowDataType.STRING, false, NORMAL, ids)),
                        "requiredArrivals", required(new Scalar(WorkflowDataType.NUMBER, false, NORMAL, ids)),
                        "frozenExpectedEdges", required(strings),
                        "frozenAt", required(new Scalar(WorkflowDataType.STRING, false, NORMAL, ids))
                ));
                Catalog catalog = new Catalog(Map.of(factId, fact), Map.of(), Map.of());
                return snapshot(slot, shape, WorkflowDataLimits.nativeMaximums(), catalog, Kind.JOIN_SUMMARY,
                        List.of(), ids, null, null);
            } catch (RuntimeException exception) {
                return Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
            }
        }

        private Demand snapshot(
                String slot,
                ObjectShape shape,
                WorkflowDataLimits limits,
                Catalog catalog,
                Kind kind,
                List<String> inputContractIds,
                List<String> sourceFactIds,
                String mappingEdgeKey,
                Map<String, Object> directMappingSemantics
        ) {
            try {
                var derivation = new WorkflowDataContractDerivation(kind, inputContractIds, sourceFactIds, mappingEdgeKey);
                var version = new WorkflowDataContractSnapshot.VersionInput(
                        view.authoringDigest(),
                        slot,
                        shape,
                        limits,
                        catalog,
                        derivation,
                        directMappingSemantics
                );
                return Demand.available(new WorkflowDataContractSnapshot(version, hasher));
            } catch (RuntimeException exception) {
                return Demand.unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason.UNRESOLVED_DEPENDENCY);
            }
        }
    }

    private record Demand(
            WorkflowDataContractSnapshot snapshot,
            WorkflowAuthoringInputAnalysis.UnavailableReason reason
    ) {
        private Demand {
            if ((snapshot == null) == (reason == null)) {
                throw WorkflowDataContractSources.invalid();
            }
        }

        private static Demand available(WorkflowDataContractSnapshot snapshot) {
            return new Demand(snapshot, null);
        }

        private static Demand unavailable(WorkflowAuthoringInputAnalysis.UnavailableReason reason) {
            return new Demand(null, reason);
        }

        private boolean available() {
            return snapshot != null;
        }
    }
}
