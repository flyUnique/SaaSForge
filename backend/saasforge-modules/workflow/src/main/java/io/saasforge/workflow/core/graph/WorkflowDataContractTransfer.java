package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.common.json.JsonValues;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.graph.WorkflowDataContractDerivation.Kind;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.Catalog;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.Fact;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.ProducerBinding;
import io.saasforge.workflow.core.graph.WorkflowDataContractSources.ReducerBinding;
import io.saasforge.workflow.core.graph.WorkflowGraphDataContractIndex.UnavailableReason;
import io.saasforge.workflow.core.graph.WorkflowLoopContractDerivation.Scope;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ListShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.ObjectShape;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Property;
import io.saasforge.workflow.core.graph.WorkflowValueShape.Scalar;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static io.saasforge.workflow.core.graph.WorkflowDataContractSlots.arrival;
import static io.saasforge.workflow.core.graph.WorkflowDataContractSlots.execution;
import static io.saasforge.workflow.core.graph.WorkflowDataContractSlots.input;
import static io.saasforge.workflow.core.graph.WorkflowDataContractSlots.port;
import static io.saasforge.workflow.core.graph.WorkflowDataContractSources.invalid;
import static io.saasforge.workflow.core.graph.WorkflowDataContractSources.limit;
import static io.saasforge.workflow.core.graph.WorkflowLoopContractDerivation.NORMAL;
import static io.saasforge.workflow.core.graph.WorkflowLoopContractDerivation.object;
import static io.saasforge.workflow.core.graph.WorkflowLoopContractDerivation.required;
import static io.saasforge.workflow.core.graph.WorkflowLoopContractDerivation.scalar;

/** One source-independent finite transfer. Its data-only sources confer no release or execution authority. */
final class WorkflowDataContractTransfer {
    interface SourceAccess {
        StartSeed start();
        OutputResolution output(WorkflowNodeDataContractRequest request);
        Optional<ReducerBinding> reducer(String loopNodeKey);
    }

    record StartSeed(WorkflowDataContractOwner owner, WorkflowStartInputContractAttestor.Mode mode,
                     WorkflowStartInputContractAttestor.CallerInputSourceFact sourceFact, String sourceFactId,
                     ObjectShape shape, WorkflowDataLimits limits) {
        StartSeed {
            if (owner == null || mode == null || sourceFact == null || sourceFactId == null || shape == null || limits == null) throw invalid();
            WorkflowValueShape.requireContractRoot(shape);
            if (!WorkflowDataLimits.startInput().equals(limits)) throw invalid();
        }
    }

    record OutputResolution(WorkflowNodeOutputContract contract, UnavailableReason unavailableReason) {
        OutputResolution { if ((contract == null) == (unavailableReason == null)) throw invalid(); }
    }

    private enum Action { SOURCE, PASS, MAPPING, CARRY, PROOF, LAST, COLLECT, REDUCE }
    private record Data(ObjectShape shape, WorkflowDataLimits limits, UnavailableReason reason) {
        static Data available(ObjectShape shape, WorkflowDataLimits limits) { return new Data(shape, limits, null); }
        static Data unavailable(UnavailableReason reason) { return new Data(null, null, reason); }
        boolean available() { return reason == null; }
    }

    private static final class Recipe {
        private final String id;
        private final Action action;
        private final Kind kind;
        private final List<String> shapeDependencies;
        private final List<String> stableDependencies;
        private final List<String> directFacts;
        private final String loop;
        private final WorkflowGraphEdge edge;
        private Data data;
        private Integer collectionBound;
        private String reducerBinding;

        private Recipe(String id, Action action, Kind kind, List<String> shapeDependencies, List<String> stableDependencies,
                List<String> directFacts, String loop, WorkflowGraphEdge edge, Data data) {
            this.id = id; this.action = action; this.kind = kind;
            this.shapeDependencies = new ArrayList<>(new LinkedHashSet<>(shapeDependencies));
            this.stableDependencies = List.copyOf(new LinkedHashSet<>(stableDependencies));
            this.directFacts = new ArrayList<>(directFacts); this.loop = loop; this.edge = edge; this.data = data;
        }
    }

    private final WorkflowTemplate snapshot;
    private final CompiledWorkflowGraph graph;
    private final SourceAccess sources;
    private final WorkflowTemplateContentHasher hasher;
    private final String digest;
    private final StartSeed start;
    private final Map<String, WorkflowNodeTemplate> nodes = new LinkedHashMap<>();
    private final Map<String, Recipe> recipes = new LinkedHashMap<>();
    private final Map<String, List<String>> reverse = new LinkedHashMap<>();
    private final Map<String, List<WorkflowInputMappingRules.AuthorEntry>> mappings = new LinkedHashMap<>();
    private final Map<String, Scope> loops;
    private final Map<String, Fact> facts = new TreeMap<>();
    private final Map<String, ProducerBinding> producers = new TreeMap<>();
    private final Map<String, ReducerBinding> reducers = new TreeMap<>();
    private final Map<String, String> nodeBindings = new HashMap<>();

    private WorkflowDataContractTransfer(WorkflowTemplate snapshot, CompiledWorkflowGraph graph,
            SourceAccess sources, WorkflowTemplateContentHasher hasher) {
        this.digest = requireAgreement(snapshot, graph, null, hasher);
        if (sources == null) throw invalid();
        this.snapshot = snapshot; this.graph = graph; this.sources = sources; this.hasher = hasher;
        snapshot.nodes().forEach(node -> nodes.put(node.nodeKey(), node));
        this.start = sources.start();
        requireStart();
        // Parse before any producer demand, preserving author edge order and the shared typed diagnostics.
        for (WorkflowGraphEdge edge : snapshot.graphDefinition().edges()) if (!edge.inputMapping().isEmpty()) {
            mappings.put(edge.edgeKey(), WorkflowInputMappingRules.parseAuthorEntries(edge.inputMapping()));
        }
        this.loops = WorkflowLoopContractDerivation.scopes(nodes, graph);
    }

    static WorkflowGraphDataContractIndex derive(WorkflowTemplate snapshot, CompiledWorkflowGraph graph,
            SourceAccess sources, WorkflowTemplateContentHasher hasher) {
        WorkflowDataContractTransfer transfer = new WorkflowDataContractTransfer(snapshot, graph, sources, hasher);
        transfer.buildRecipes();
        transfer.schedule();
        transfer.invalidateUnprovedLoops();
        return transfer.materialize();
    }

    static void admit(WorkflowTemplate snapshot, WorkflowTemplateContentHasher hasher) {
        WorkflowDataContractOwner.from(snapshot);
        if (hasher == null || snapshot.flowMode() != WorkflowFlowMode.GRAPH) throw invalid();
        inspectAuthoringMetadata(snapshot, hasher);
    }

    static String requireAgreement(WorkflowTemplate snapshot, CompiledWorkflowGraph graph, String claimed,
            WorkflowTemplateContentHasher hasher) {
        admit(snapshot, hasher);
        if (graph == null || !snapshot.flowCode().equals(graph.flowCode()) || snapshot.version() != graph.version()) throw invalid();
        Map<String, List<WorkflowGraphEdge>> outgoing = new LinkedHashMap<>(), incoming = new LinkedHashMap<>();
        List<String> starts = new ArrayList<>(), ends = new ArrayList<>();
        for (WorkflowNodeTemplate node : snapshot.nodes()) {
            WorkflowDataContractSources.requireKey(node.nodeKey());
            if (outgoing.put(node.nodeKey(), new ArrayList<>()) != null) throw invalid();
            incoming.put(node.nodeKey(), new ArrayList<>());
            if (node.nodeType() == WorkflowNodeType.START) starts.add(node.nodeKey());
            if (node.nodeType() == WorkflowNodeType.END) ends.add(node.nodeKey());
        }
        Set<String> edges = new LinkedHashSet<>();
        for (WorkflowGraphEdge edge : snapshot.graphDefinition().edges()) {
            WorkflowDataContractSources.requireKey(edge.edgeKey()); WorkflowDataContractSources.requireKey(edge.sourcePort());
            if (!edges.add(edge.edgeKey()) || !outgoing.containsKey(edge.sourceNodeKey()) || !incoming.containsKey(edge.targetNodeKey())) throw invalid();
            outgoing.get(edge.sourceNodeKey()).add(edge); incoming.get(edge.targetNodeKey()).add(edge);
        }
        if (!starts.equals(List.of(graph.startNodeKey())) || !ends.equals(graph.endNodeKeys())
                || !outgoing.equals(graph.outgoingEdges()) || !incoming.equals(graph.incomingEdges())) throw invalid();
        String actual = hasher.authoringDigest(snapshot);
        if (claimed != null && !claimed.equals(actual)) throw invalid();
        return actual;
    }

    private void requireStart() {
        if (start == null || !WorkflowDataContractOwner.from(snapshot).equals(start.owner())
                || !graph.startNodeKey().equals(start.sourceFact().nodeKey())) throw invalid();
        Fact fact = new WorkflowDataContractSources.CallerInput(start.sourceFact());
        if (!WorkflowDataContractSources.factId(fact, hasher).equals(start.sourceFactId())) throw invalid();
        Catalog catalog = new Catalog(Map.of(start.sourceFactId(), fact), Map.of(), Map.of());
        if (!WorkflowDataContractSources.validateOrigins(start.shape(), catalog, true).equals(Set.of(start.sourceFactId()))
                || start.mode() == WorkflowStartInputContractAttestor.Mode.EMPTY && !start.shape().properties().isEmpty()
                || start.mode() == WorkflowStartInputContractAttestor.Mode.DECLARED && start.shape().properties().isEmpty()) throw invalid();
        facts.put(start.sourceFactId(), fact);
    }

    private void buildRecipes() {
        for (WorkflowNodeTemplate node : nodes.values()) {
            String key = node.nodeKey();
            switch (node.nodeType()) {
                case START -> source(input(key), Kind.START, Data.available(start.shape(), start.limits()), List.of(start.sourceFactId()));
                case JOIN -> join(node);
                case LOOP -> carry(loops.get(key));
                default -> {
                    List<String> incoming = graph.incomingEdges(key).stream().map(edge -> arrival(edge.edgeKey())).toList();
                    if (incoming.size() == 1) pass(input(key), incoming.getFirst());
                    else source(input(key), Kind.PASSTHROUGH, Data.unavailable(UnavailableReason.SOURCE_CONTRACT_UNAVAILABLE), List.of());
                }
            }
            Set<String> ports = ports(key);
            switch (node.nodeType()) {
                case START, CONDITION, FORK -> {
                    pass(execution(key), input(key));
                    ports.forEach(name -> pass(port(key, name), input(key)));
                }
                case JOIN -> { /* Independent summary recipes were installed with the input. */ }
                case HTTP -> httpOutput(node, ports);
                case END -> {
                    source(execution(key), Kind.NO_OUTPUT, Data.unavailable(UnavailableReason.NO_OUTPUT), List.of());
                    ports.forEach(name -> source(port(key, name), Kind.NO_OUTPUT, Data.unavailable(UnavailableReason.NO_OUTPUT), List.of()));
                }
                case LOOP -> {
                    pass(execution(key), input(key));
                    ports.stream().filter(name -> !name.equals("done")).forEach(name -> pass(port(key, name), input(key)));
                    done(loops.get(key));
                }
                default -> producer(node, ports);
            }
        }
        for (WorkflowGraphEdge edge : snapshot.graphDefinition().edges()) {
            String source = port(edge.sourceNodeKey(), edge.sourcePort());
            if (edge.inputMapping().isEmpty()) pass(arrival(edge.edgeKey()), source);
            else add(new Recipe(arrival(edge.edgeKey()), Action.MAPPING, Kind.MAPPING, List.of(source), List.of(source), List.of(), null, edge, null));
        }
        // Aggregation cannot query a reducer until every carry obligation used by its inputs has passed.
        for (Scope scope : loops.values()) {
            Recipe done = recipes.get(port(scope.node().nodeKey(), "done"));
            Set<String> visited = new LinkedHashSet<>();
            ArrayDeque<String> queue = new ArrayDeque<>(done.shapeDependencies);
            while (!queue.isEmpty()) {
                String id = queue.removeFirst();
                if (!visited.add(id)) continue;
                Recipe recipe = recipes.get(id);
                if (recipe.action == Action.CARRY) {
                    String proof = proof(recipe.loop);
                    if (!done.shapeDependencies.contains(proof)) done.shapeDependencies.add(proof);
                }
                queue.addAll(recipe.shapeDependencies);
            }
        }
    }

    private void add(Recipe recipe) { if (recipes.putIfAbsent(recipe.id, recipe) != null) throw invalid(); }
    private void source(String id, Kind kind, Data data, List<String> directFacts) {
        add(new Recipe(id, Action.SOURCE, kind, List.of(), List.of(), directFacts, null, null, data));
    }
    private void pass(String id, String from) {
        add(new Recipe(id, Action.PASS, Kind.PASSTHROUGH, List.of(from), List.of(from), List.of(), null, null, null));
    }
    private Set<String> ports(String node) {
        Set<String> ports = new LinkedHashSet<>(); graph.outgoingEdges(node).forEach(edge -> ports.add(edge.sourcePort())); return ports;
    }
    private static String proof(String loop) { return "proof:" + loop; }

    private void join(WorkflowNodeTemplate node) {
        int incoming = graph.incomingEdges(node.nodeKey()).size();
        WorkflowJoinConfig.resolve(node, incoming);
        String fact = envelope(node.nodeKey(), WorkflowDataContractSources.EnvelopeVersion.JOIN_SUMMARY_V1);
        List<String> ids = List.of(fact);
        var strings = new ListShape(false, NORMAL, ids, 0, incoming, scalar(WorkflowDataType.STRING, ids));
        ObjectShape shape = object(ids, Map.of("arrivedEdges", required(strings), "joinMode", required(scalar(WorkflowDataType.STRING, ids)),
                "requiredArrivals", required(scalar(WorkflowDataType.NUMBER, ids)), "frozenExpectedEdges", required(strings),
                "frozenAt", required(scalar(WorkflowDataType.STRING, ids))));
        Data data = Data.available(shape, WorkflowDataLimits.nativeMaximums());
        source(input(node.nodeKey()), Kind.JOIN_SUMMARY, data, ids);
        source(execution(node.nodeKey()), Kind.JOIN_SUMMARY, data, ids);
        ports(node.nodeKey()).forEach(name -> source(port(node.nodeKey(), name), Kind.JOIN_SUMMARY, data, ids));
    }

    private void httpOutput(WorkflowNodeTemplate node, Set<String> ports) {
        String key = node.nodeKey();
        String fact = envelope(key, WorkflowDataContractSources.EnvelopeVersion.HTTP_RESULT_V1);
        List<String> ids = List.of(fact);
        var outcome = required(scalar(WorkflowDataType.STRING, ids));
        var status = scalar(WorkflowDataType.NUMBER, ids);
        var duration = scalar(WorkflowDataType.NUMBER, ids);
        var digest = scalar(WorkflowDataType.STRING, ids);
        var general = object(ids, Map.of("outcome", outcome, "statusCode", new Property(false, status),
                "durationMillis", new Property(false, duration), "responseDigest", new Property(false, digest)));
        var success = object(ids, Map.of("outcome", outcome, "statusCode", required(status),
                "durationMillis", new Property(false, duration), "responseDigest", new Property(false, digest)));
        var limits = WorkflowDataLimits.nativeMaximums();
        source(execution(key), Kind.HTTP_RESULT, Data.available(general, limits), ids);
        for (String port : ports) {
            source(port(key, port), Kind.HTTP_RESULT, Data.available("success".equals(port) ? success : general, limits), ids);
        }
    }

    private void producer(WorkflowNodeTemplate node, Set<String> ports) {
        var request = new WorkflowNodeDataContractRequest(snapshot.appId(), snapshot.tenantId(), snapshot.flowCode(), snapshot.version(), node, ports);
        OutputResolution response = sources.output(request);
        if (response == null) throw invalid();
        WorkflowNodeOutputContract contract = response.contract();
        UnavailableReason reason = response.unavailableReason();
        if (contract != null && !matches(contract, request, ports)) reason = UnavailableReason.SHAPE_UNREPRESENTABLE;
        if (reason != null) {
            Data unavailable = Data.unavailable(reason);
            source(execution(node.nodeKey()), Kind.PRODUCER, unavailable, List.of());
            ports.forEach(name -> source(port(node.nodeKey(), name), Kind.PRODUCER, unavailable, List.of()));
            return;
        }
        facts.putAll(contract.sources().sourceFacts()); producers.putAll(contract.sources().producerBindings());
        String binding = WorkflowDataContractSources.producerBindingId(contract.producerBinding(), hasher);
        nodeBindings.put(node.nodeKey(), binding);
        List<String> direct = contract.sources().sourceFacts().entrySet().stream()
                .filter(entry -> entry.getValue() instanceof WorkflowDataContractSources.RegisteredProducer).map(Map.Entry::getKey).toList();
        source(execution(node.nodeKey()), Kind.PRODUCER, Data.available(contract.executionOutputShape(), contract.limits()), direct);
        for (String name : ports) source(port(node.nodeKey(), name), Kind.PRODUCER, Data.available(contract.outputShapesByPort().get(name), contract.limits()), direct);
    }

    static boolean matches(WorkflowNodeOutputContract contract, WorkflowNodeDataContractRequest request, Set<String> ports) {
        ProducerBinding binding = contract.producerBinding();
        return binding.appId().equals(request.appId()) && (binding.tenantId() == null || binding.tenantId().equals(request.tenantId()))
                && contract.sources().sourceFacts().values().stream().allMatch(fact -> fact.nodeKey().equals(request.node().nodeKey()))
                && contract.outputShapesByPort().keySet().equals(ports);
    }

    private void carry(Scope scope) {
        String key = scope.node().nodeKey();
        List<String> entries = scope.entries().stream().map(edge -> arrival(edge.edgeKey())).toList();
        List<String> stable = new ArrayList<>(entries);
        scope.backedges().forEach(edge -> stable.add(arrival(edge.edgeKey())));
        Data known = scope.unsupported() ? Data.unavailable(UnavailableReason.LOOP_NESTING_UNSUPPORTED)
                : entries.size() != 1 ? Data.unavailable(UnavailableReason.LOOP_CARRY_NOT_INVARIANT) : null;
        add(new Recipe(input(key), Action.CARRY, Kind.LOOP_CARRY, known == null ? entries : List.of(), stable, List.of(), key, null, known));
        List<String> dependencies = new ArrayList<>(List.of(input(key)));
        scope.backedges().forEach(edge -> dependencies.add(arrival(edge.edgeKey())));
        add(new Recipe(proof(key), Action.PROOF, Kind.LOOP_CARRY, known == null ? dependencies : List.of(), List.of(), List.of(), key, null, known));
    }

    private void done(Scope scope) {
        String key = scope.node().nodeKey();
        var strategy = WorkflowLoopOutputConfig.resolve(scope.node());
        List<String> stable = new ArrayList<>(List.of(input(key)));
        if (strategy != WorkflowLoopOutputConfig.OutputStrategy.LAST) scope.bodyNodes().forEach(node -> stable.add(execution(node)));
        List<String> dependencies = new ArrayList<>(stable); dependencies.add(proof(key));
        add(new Recipe(port(key, "done"), Action.valueOf(strategy.name()), Kind.valueOf("LOOP_" + strategy.name()),
                dependencies, stable, List.of(), key, null, null));
    }

    private void schedule() {
        Map<String, Integer> indegrees = new LinkedHashMap<>();
        for (Recipe recipe : recipes.values()) {
            indegrees.put(recipe.id, recipe.shapeDependencies.size());
            for (String dependency : recipe.shapeDependencies) {
                if (!recipes.containsKey(dependency)) throw invalid();
                reverse.computeIfAbsent(dependency, ignored -> new ArrayList<>()).add(recipe.id);
            }
        }
        ArrayDeque<String> queue = new ArrayDeque<>();
        indegrees.forEach((key, count) -> { if (count == 0) queue.addLast(key); });
        Set<String> evaluated = new LinkedHashSet<>();
        while (!queue.isEmpty()) {
            Recipe recipe = recipes.get(queue.removeFirst());
            evaluated.add(recipe.id);
            if (recipe.data == null) recipe.data = evaluate(recipe);
            for (String dependent : reverse.getOrDefault(recipe.id, List.of())) {
                if (indegrees.merge(dependent, -1, Integer::sum) == 0) queue.addLast(dependent);
            }
        }
        for (Recipe recipe : recipes.values()) if (!evaluated.contains(recipe.id)) {
            recipe.data = Data.unavailable(recipe.action == Action.PROOF ? UnavailableReason.LOOP_NESTING_UNSUPPORTED : UnavailableReason.SOURCE_CONTRACT_UNAVAILABLE);
        }
    }

    private Data evaluate(Recipe recipe) {
        if (recipe.action == Action.PROOF) {
            Data carry = recipes.get(input(recipe.loop)).data;
            if (!carry.available()) return Data.unavailable(UnavailableReason.LOOP_CARRY_NOT_INVARIANT);
            for (WorkflowGraphEdge edge : loops.get(recipe.loop).backedges()) {
                Data back = recipes.get(arrival(edge.edgeKey())).data;
                if (!back.available() || !WorkflowLoopContractDerivation.semanticEquals(carry.shape(), back.shape())) {
                    return Data.unavailable(UnavailableReason.LOOP_CARRY_NOT_INVARIANT);
                }
            }
            return carry;
        }
        if (recipe.action == Action.LAST || recipe.action == Action.COLLECT || recipe.action == Action.REDUCE) return aggregate(recipe);
        Data from = recipes.get(recipe.shapeDependencies.getFirst()).data;
        if (!from.available()) return Data.unavailable(recipe.action == Action.CARRY
                ? UnavailableReason.LOOP_CARRY_NOT_INVARIANT : UnavailableReason.SOURCE_CONTRACT_UNAVAILABLE);
        if (recipe.action == Action.MAPPING) {
            var authors = mappings.get(recipe.edge.edgeKey());
            ObjectShape target = WorkflowInputMappingRules.aliasShape(from.shape(), authors);
            WorkflowInputMappingRules.compileSchemas(authors, WorkflowInputMappingRules.tree(from.shape(), target, authors));
            return Data.available(target, WorkflowDataLimits.nativeMaximums());
        }
        return from;
    }

    private Data aggregate(Recipe recipe) {
        Scope scope = loops.get(recipe.loop);
        for (String dependency : recipe.shapeDependencies) if (recipes.get(dependency).action == Action.PROOF) {
            Data proof = recipes.get(dependency).data;
            if (!proof.available()) return Data.unavailable(proof.reason());
        }
        Data carry = recipes.get(input(recipe.loop)).data;
        if (!carry.available()) return Data.unavailable(UnavailableReason.LOOP_CARRY_NOT_INVARIANT);
        if (recipe.action == Action.LAST) return carry;
        Map<String, ObjectShape> body = new TreeMap<>();
        for (String key : scope.bodyNodes()) {
            Data output = recipes.get(execution(key)).data;
            if (!output.available()) return Data.unavailable(recipe.action == Action.COLLECT
                    ? UnavailableReason.LOOP_COLLECT_BODY_SHAPE_MISMATCH : UnavailableReason.LOOP_REDUCER_CONTRACT_UNAVAILABLE);
            body.put(key, output.shape());
        }
        if (body.isEmpty()) return Data.unavailable(recipe.action == Action.COLLECT
                ? UnavailableReason.LOOP_COLLECT_BODY_SHAPE_MISMATCH : UnavailableReason.LOOP_REDUCER_CONTRACT_UNAVAILABLE);
        if (recipe.action == Action.COLLECT) {
            ObjectShape sample = body.values().iterator().next();
            if (body.values().stream().anyMatch(shape -> !WorkflowLoopContractDerivation.semanticEquals(sample, shape))) {
                return Data.unavailable(UnavailableReason.LOOP_COLLECT_BODY_SHAPE_MISMATCH);
            }
            int bound = WorkflowLoopContractDerivation.collectionBound(scope, graph);
            int iterations = WorkflowLoopConfig.requireMaxIterations(scope.node());
            if (bound < 1 || bound > 512 || iterations > 512) return Data.unavailable(UnavailableReason.LIMIT_EXCEEDED);
            String fact = envelope(recipe.loop, WorkflowDataContractSources.EnvelopeVersion.LOOP_COLLECT_V1);
            try {
                ObjectShape shape = WorkflowLoopContractDerivation.collect(carry.shape(), sample, iterations, bound, fact);
                recipe.directFacts.add(fact); recipe.collectionBound = bound;
                return Data.available(shape, WorkflowDataLimits.nativeMaximums());
            } catch (WorkflowDataContractException exception) { return Data.unavailable(UnavailableReason.LIMIT_EXCEEDED); }
        }
        Optional<ReducerBinding> selected = sources.reducer(recipe.loop);
        if (selected == null) throw invalid();
        if (selected.isEmpty()) return Data.unavailable(UnavailableReason.LOOP_REDUCER_CONTRACT_UNAVAILABLE);
        ReducerBinding binding = selected.get();
        if (!binding.declaration().reducerKey().equals(WorkflowLoopOutputConfig.reducerKey(scope.node()))) throw invalid();
        if (!WorkflowLoopContractDerivation.accepts(binding.declaration(), body)) return Data.unavailable(UnavailableReason.LOOP_REDUCER_CONTRACT_UNAVAILABLE);
        String bindingId = WorkflowDataContractSources.reducerBindingId(binding, hasher);
        Fact reducerFact = new WorkflowDataContractSources.RegisteredProducer(recipe.loop, null, bindingId,
                WorkflowDataContractSources.ClassificationNamespace.WORKFLOW, binding.declaration().outputShape().protection().classification().name());
        String fact = WorkflowDataContractSources.factId(reducerFact, hasher);
        String envelope = envelope(recipe.loop, WorkflowDataContractSources.EnvelopeVersion.LOOP_REDUCE_V1);
        List<ObjectShape> consumed = new ArrayList<>(List.of(carry.shape())); consumed.addAll(body.values());
        try {
            ObjectShape shape = WorkflowLoopContractDerivation.reduce(binding.declaration(), consumed, fact, envelope);
            facts.put(fact, reducerFact); reducers.put(bindingId, binding);
            recipe.directFacts.add(fact); recipe.directFacts.add(envelope); recipe.reducerBinding = bindingId;
            return Data.available(shape, binding.declaration().limits());
        } catch (WorkflowDataContractException exception) { return Data.unavailable(UnavailableReason.LIMIT_EXCEEDED); }
    }

    private String envelope(String node, WorkflowDataContractSources.EnvelopeVersion version) {
        Fact fact = new WorkflowDataContractSources.Envelope(node, version);
        String id = WorkflowDataContractSources.factId(fact, hasher); facts.put(id, fact); return id;
    }

    private void invalidateUnprovedLoops() {
        for (Scope scope : loops.values()) {
            String key = scope.node().nodeKey();
            Data proof = recipes.get(proof(key)).data;
            if (proof.available()) continue;
            ArrayDeque<String> queue = new ArrayDeque<>(List.of(input(key), port(key, "done")));
            Set<String> visited = new LinkedHashSet<>();
            while (!queue.isEmpty()) {
                String id = queue.removeFirst();
                if (!visited.add(id)) continue;
                Recipe recipe = recipes.get(id);
                UnavailableReason reason = id.equals(input(key)) || id.equals(execution(key)) || ports(key).stream().anyMatch(name -> id.equals(port(key, name)))
                        ? proof.reason() : UnavailableReason.SOURCE_CONTRACT_UNAVAILABLE;
                recipe.data = Data.unavailable(reason); recipe.collectionBound = null; recipe.reducerBinding = null;
                queue.addAll(reverse.getOrDefault(id, List.of()));
            }
        }
    }

    private sealed interface Step permits Member, Item { }
    private record Member(String key) implements Step { }
    private enum Item implements Step { INSTANCE }
    private record Address(String slot, List<Step> path) { }
    private static final class Origin {
        private final Set<String> direct = new TreeSet<>();
        private final Set<Address> dependencies = new LinkedHashSet<>();
    }

    private WorkflowGraphDataContractIndex materialize() {
        Map<Address, Origin> origins = new LinkedHashMap<>();
        for (Recipe recipe : recipes.values()) if (recipe.action != Action.PROOF && recipe.data.available()) {
            positions(recipe.id, List.of(), recipe.data.shape(), origins);
        }
        for (Recipe recipe : recipes.values()) if (recipe.action != Action.PROOF && recipe.data.available()) linkOrigins(recipe, origins);
        Map<Address, List<String>> closed = new HashMap<>();
        for (Address address : origins.keySet()) {
            Set<Address> visited = new LinkedHashSet<>(); Set<String> collected = new TreeSet<>();
            ArrayDeque<Address> queue = new ArrayDeque<>(List.of(address));
            while (!queue.isEmpty()) {
                Address next = queue.removeFirst();
                if (!visited.add(next)) continue;
                Origin origin = origins.get(next);
                if (origin == null) throw invalid();
                collected.addAll(origin.direct);
                if (collected.size() > 1024) throw limit();
                queue.addAll(origin.dependencies);
            }
            closed.put(address, List.copyOf(collected));
        }
        Map<String, WorkflowGraphDataContractIndex.State> contracts = new TreeMap<>();
        Set<String> retained = new TreeSet<>();
        for (Recipe recipe : recipes.values()) {
            if (recipe.action == Action.PROOF) continue;
            if (!recipe.data.available()) { contracts.put(recipe.id, new WorkflowGraphDataContractIndex.Unavailable(recipe.data.reason())); continue; }
            ObjectShape shape = (ObjectShape) rebuild(recipe.id, List.of(), recipe.data.shape(), closed);
            Set<String> ids = new TreeSet<>(recipe.directFacts); WorkflowLoopContractDerivation.collectFacts(shape, ids);
            retained.addAll(ids);
            var derivation = new WorkflowDataContractDerivation(recipe.kind, recipe.stableDependencies, recipe.directFacts,
                    recipe.edge == null ? null : recipe.edge.edgeKey());
            var version = new WorkflowDataContractSnapshot.VersionInput(digest, recipe.id, shape, recipe.data.limits(), catalog(ids), derivation,
                    recipe.edge == null ? null : recipe.edge.inputMapping());
            contracts.put(recipe.id, new WorkflowGraphDataContractIndex.Available(new WorkflowDataContractSnapshot(version, hasher)));
        }
        Map<String, String> inputs = new TreeMap<>();
        Map<String, WorkflowGraphDataContractIndex.NodeOutput> outputs = new TreeMap<>();
        for (String node : nodes.keySet()) {
            inputs.put(node, input(node));
            Map<String, WorkflowGraphDataContractIndex.Port> ports = new TreeMap<>();
            for (String name : ports(node)) {
                var phase = !loops.containsKey(node) ? WorkflowGraphDataContractIndex.Phase.DIRECT
                        : name.equals("done") ? WorkflowGraphDataContractIndex.Phase.POST_AGGREGATION : WorkflowGraphDataContractIndex.Phase.PRE_AGGREGATION;
                ports.put(name, new WorkflowGraphDataContractIndex.Port(phase, port(node, name)));
            }
            outputs.put(node, new WorkflowGraphDataContractIndex.NodeOutput(execution(node), nodeBindings.get(node), ports));
        }
        Map<String, WorkflowGraphDataContractIndex.EdgeArrival> arrivals = new TreeMap<>();
        Map<String, WorkflowGraphEdge> edges = new TreeMap<>();
        for (WorkflowGraphEdge edge : snapshot.graphDefinition().edges()) {
            edges.put(edge.edgeKey(), edge);
            arrivals.put(edge.edgeKey(), new WorkflowGraphDataContractIndex.EdgeArrival(edge.sourceNodeKey(), edge.sourcePort(), edge.targetNodeKey(),
                    port(edge.sourceNodeKey(), edge.sourcePort()), arrival(edge.edgeKey())));
        }
        Map<String, WorkflowGraphDataContractIndex.Loop> loopMetadata = new TreeMap<>();
        loops.forEach((key, scope) -> {
            Recipe done = recipes.get(port(key, "done"));
            loopMetadata.put(key, new WorkflowGraphDataContractIndex.Loop(WorkflowLoopOutputConfig.resolve(scope.node()), input(key), port(key, "body"), port(key, "done"),
                    scope.bodyNodes().stream().map(WorkflowDataContractSlots::execution).toList(), scope.backedges().stream().map(WorkflowGraphEdge::edgeKey).toList(),
                    done.data.available() ? done.reducerBinding : null, WorkflowLoopConfig.requireMaxIterations(scope.node()), done.data.available() ? done.collectionBound : null));
        });
        return new WorkflowGraphDataContractIndex(start.owner(), digest, start.mode(), graph.startNodeKey(), contracts, inputs, outputs,
                arrivals, loopMetadata, catalog(retained), edges);
    }

    private Catalog catalog(Set<String> ids) {
        Map<String, Fact> selected = new TreeMap<>(); Map<String, ProducerBinding> producerBindings = new TreeMap<>(); Map<String, ReducerBinding> reducerBindings = new TreeMap<>();
        if (ids.size() > 1024) throw limit();
        for (String id : ids) {
            Fact fact = facts.get(id); if (fact == null) throw invalid(); selected.put(id, fact);
            if (fact instanceof WorkflowDataContractSources.RegisteredProducer registered) {
                if (registered.producerBindingId() != null) producerBindings.put(registered.producerBindingId(), producers.get(registered.producerBindingId()));
                else reducerBindings.put(registered.reducerBindingId(), reducers.get(registered.reducerBindingId()));
            }
        }
        return new Catalog(selected, producerBindings, reducerBindings);
    }

    private void positions(String slot, List<Step> path, WorkflowValueShape shape, Map<Address, Origin> origins) {
        if (origins.size() == 4096) throw limit();
        Origin origin = new Origin(); origin.direct.addAll(shape.sourceFactIds()); origins.put(new Address(slot, path), origin);
        switch (shape) {
            case Scalar ignored -> { }
            case ObjectShape object -> object.properties().forEach((key, property) -> positions(slot, child(path, new Member(key)), property.shape(), origins));
            case ListShape list -> positions(slot, child(path, Item.INSTANCE), list.items(), origins);
        }
    }

    private void linkOrigins(Recipe recipe, Map<Address, Origin> origins) {
        switch (recipe.action) {
            case PASS, LAST -> linkTree(origins, recipe.id, List.of(), recipe.stableDependencies.getFirst(), List.of(), recipe.data.shape());
            case CARRY -> { for (String dependency : recipe.stableDependencies) linkTree(origins, recipe.id, List.of(), dependency, List.of(), recipe.data.shape()); }
            case MAPPING -> {
                String source = recipe.stableDependencies.getFirst();
                for (var author : mappings.get(recipe.edge.edgeKey())) {
                    List<Step> targetPath = members(author.targetSegments()), sourcePath = members(author.sourceSegments());
                    WorkflowValueShape target = at(recipe.data.shape(), targetPath);
                    linkTree(origins, recipe.id, targetPath, source, sourcePath, target);
                    for (int length = 0; length < sourcePath.size(); length++) {
                        origins.get(new Address(recipe.id, targetPath)).dependencies.add(new Address(source, List.copyOf(sourcePath.subList(0, length))));
                    }
                }
            }
            case COLLECT -> {
                linkTree(origins, recipe.id, members(List.of("lastOutputRefs")), input(recipe.loop), List.of(), recipes.get(input(recipe.loop)).data.shape());
                List<Step> path = List.of(new Member("iterations"), Item.INSTANCE, new Member("nodeOutputs"), Item.INSTANCE, new Member("outputRefs"));
                for (String node : loops.get(recipe.loop).bodyNodes()) linkTree(origins, recipe.id, path, execution(node), List.of(), recipes.get(execution(node)).data.shape());
            }
            case REDUCE -> {
                List<Address> consumed = origins.keySet().stream().filter(address -> recipe.stableDependencies.contains(address.slot())).toList();
                origins.forEach((address, origin) -> {
                    if (address.slot().equals(recipe.id) && !address.path().isEmpty()
                            && address.path().getFirst() instanceof Member member && !WorkflowLoopContractDerivation.ENGINE_KEYS.contains(member.key())) {
                        origin.dependencies.addAll(consumed);
                    }
                });
            }
            default -> { }
        }
    }

    private void linkTree(Map<Address, Origin> origins, String target, List<Step> targetPath, String source, List<Step> sourcePath, WorkflowValueShape shape) {
        Origin origin = origins.get(new Address(target, targetPath));
        if (origin == null || !origins.containsKey(new Address(source, sourcePath))) throw invalid();
        origin.dependencies.add(new Address(source, sourcePath));
        switch (shape) {
            case Scalar ignored -> { }
            case ObjectShape object -> object.properties().forEach((key, property) -> linkTree(origins, target, child(targetPath, new Member(key)),
                    source, child(sourcePath, new Member(key)), property.shape()));
            case ListShape list -> linkTree(origins, target, child(targetPath, Item.INSTANCE), source, child(sourcePath, Item.INSTANCE), list.items());
        }
    }

    private static List<Step> members(List<String> keys) { return keys.stream().<Step>map(Member::new).toList(); }
    private static List<Step> child(List<Step> path, Step step) { List<Step> result = new ArrayList<>(path); result.add(step); return List.copyOf(result); }
    private static WorkflowValueShape at(WorkflowValueShape shape, List<Step> path) {
        for (Step step : path) shape = step instanceof Member member ? ((ObjectShape) shape).properties().get(member.key()).shape() : ((ListShape) shape).items();
        return shape;
    }
    private WorkflowValueShape rebuild(String slot, List<Step> path, WorkflowValueShape shape, Map<Address, List<String>> closed) {
        List<String> ids = closed.get(new Address(slot, path));
        return switch (shape) {
            case Scalar scalar -> new Scalar(scalar.type(), scalar.nullable(), scalar.protection(), ids);
            case ObjectShape object -> {
                Map<String, Property> properties = new TreeMap<>();
                object.properties().forEach((key, property) -> properties.put(key, new Property(property.required(), rebuild(slot, child(path, new Member(key)), property.shape(), closed))));
                yield new ObjectShape(object.nullable(), object.protection(), ids, properties);
            }
            case ListShape list -> new ListShape(list.nullable(), list.protection(), ids, list.minItems(), list.maxItems(), rebuild(slot, child(path, Item.INSTANCE), list.items(), closed));
        };
    }

    private record InspectionFrame(Object value, int depth, boolean exitContainer) { }

    static void inspectAuthoringMetadata(WorkflowTemplate snapshot, WorkflowTemplateContentHasher hasher) {
        if (snapshot.nodes().size() > 256 || snapshot.graphDefinition().edges().size() > 512) throw limit();
        ArrayDeque<InspectionFrame> stack = new ArrayDeque<>();
        stack.push(new InspectionFrame(hasher.authoringValue(snapshot), 0, false));
        IdentityHashMap<Object, Boolean> active = new IdentityHashMap<>();
        long bytes = 0, positions = 1;
        while (!stack.isEmpty()) {
            InspectionFrame frame = stack.pop(); Object value = frame.value();
            if (frame.exitContainer()) { active.remove(value); continue; }
            if (frame.depth() > 64) throw limit();
            if (value instanceof Map<?, ?> map || value instanceof List<?>) {
                if (active.put(value, Boolean.TRUE) != null) throw invalid();
                int size = value instanceof Map<?, ?> object ? object.size() : ((List<?>) value).size();
                positions += (value instanceof Map<?, ?> ? 2L : 1L) * size;
                if (positions > 65536) throw limit();
                bytes += 2L + Math.max(0, size - 1) + (value instanceof Map<?, ?> ? size : 0);
                if (bytes > 2097152) throw limit();
                stack.push(new InspectionFrame(value, frame.depth(), true));
                if (value instanceof Map<?, ?> object) {
                    for (Map.Entry<?, ?> entry : object.entrySet()) {
                        if (!(entry.getKey() instanceof String key)) throw invalid();
                        bytes += scalarBytes(key, 2097152 - bytes, hasher);
                        if (bytes > 2097152) throw limit();
                        stack.push(new InspectionFrame(entry.getValue(), frame.depth() + 1, false));
                    }
                } else for (Object item : (List<?>) value) stack.push(new InspectionFrame(item, frame.depth() + 1, false));
            } else {
                bytes += scalarBytes(value, 2097152 - bytes, hasher);
                if (bytes > 2097152) throw limit();
            }
        }
    }

    private static int scalarBytes(Object value, long remaining, WorkflowTemplateContentHasher hasher) {
        if (value == null) return 4;
        if (value.getClass() == String.class) {
            String text = (String) value;
            if (text.length() > remaining) throw limit();
            try { JsonValues.requireValidUtf16(text, "Workflow metadata string"); }
            catch (IllegalArgumentException exception) { throw invalid(); }
            return hasher.canonicalJsonBytes(text).length;
        }
        if (value.getClass() == Boolean.class) return Boolean.TRUE.equals(value) ? 4 : 5;
        Class<?> type = value.getClass();
        if (type != Byte.class && type != Short.class && type != Integer.class && type != Long.class
                && type != BigInteger.class && type != BigDecimal.class && type != Float.class && type != Double.class) throw invalid();
        if (value instanceof BigInteger integer && integer.bitLength() > 4096
                || value instanceof BigDecimal decimal && decimal.unscaledValue().bitLength() > 4096) throw limit();
        byte[] encoded;
        try { encoded = hasher.canonicalJsonBytes(value); }
        catch (IllegalArgumentException | ArithmeticException exception) { throw invalid(); }
        if (encoded.length > 1024) throw limit();
        return encoded.length;
    }
}
