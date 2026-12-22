package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.condition.CompiledWorkflowCondition;
import io.saasforge.workflow.core.condition.WorkflowConditionBuilderCompiler;
import io.saasforge.workflow.core.condition.WorkflowConditionCompiler;
import io.saasforge.workflow.core.condition.WorkflowConditionConfigCodec;
import io.saasforge.workflow.core.condition.WorkflowConditionValidationException;
import io.saasforge.workflow.core.condition.WorkflowExpressionCompileMode;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.core.template.WorkflowTemplateDiagnosticMapper;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationException;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;

public final class WorkflowGraphReleaseCompiler {
    private final WorkflowGraphCompiler topology;
    private final WorkflowConditionConfigCodec codec;
    private final WorkflowConditionCompiler conditions;
    private final WorkflowEdgeInputMappingCompiler mappings;
    private final WorkflowNodeDataContractResolver contracts;
    private final WorkflowTemplateContentHasher hasher;
    private final WorkflowGraphDataContractResolver dataContracts;

    public WorkflowGraphReleaseCompiler(WorkflowGraphCompiler topology, WorkflowConditionConfigCodec codec,
            WorkflowConditionCompiler conditions, WorkflowEdgeInputMappingCompiler mappings,
            WorkflowNodeDataContractResolver contracts, WorkflowTemplateContentHasher hasher) {
        this(topology, codec, conditions, mappings, contracts, hasher,
                new WorkflowGraphDataContractResolver(topology, new WorkflowStartInputContractAttestor(hasher), List.of(),
                        io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry.empty(), hasher));
    }

    public WorkflowGraphReleaseCompiler(WorkflowGraphCompiler topology, WorkflowConditionConfigCodec codec,
            WorkflowConditionCompiler conditions, WorkflowEdgeInputMappingCompiler mappings,
            WorkflowNodeDataContractResolver contracts, WorkflowTemplateContentHasher hasher,
            WorkflowGraphDataContractResolver dataContracts) {
        this.topology = Objects.requireNonNull(topology, "topology");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.conditions = Objects.requireNonNull(conditions, "conditions");
        this.mappings = Objects.requireNonNull(mappings, "mappings");
        this.contracts = Objects.requireNonNull(contracts, "contracts");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.dataContracts = Objects.requireNonNull(dataContracts, "dataContracts");
    }

    public CompiledWorkflowRelease compileForPublish(WorkflowTemplate persistedTemplate) {
        WorkflowConditionCompiler.requirePersistedIdentity(persistedTemplate);
        String authoringDigest = hasher.authoringDigest(persistedTemplate);
        Compilation compiled = compile(persistedTemplate, WorkflowExpressionCompileMode.PUBLISH, authoringDigest);
        if (!compiled.errors().isEmpty()) { throw new WorkflowTemplateValidationException(compiled.errors()); }
        CompiledWorkflowGraph graph = compiled.graph();
        List<String> ends = graph.endNodeKeys().stream().sorted().toList();
        String graphDigest = hasher.graphDigest(WorkflowCompiledWire.graphValue(graph.startNodeKey(), ends, compiled.edges()));
        Map<String, Object> raw = new WorkflowCompiledWire(hasher).write(new WorkflowCompiledExecutionSnapshot(graphDigest,
                graph.startNodeKey(), ends, compiled.edges(), compiled.conditions(), compiled.mappings(), authoringDigest));
        return new CompiledWorkflowRelease(raw, hasher.releaseHash(authoringDigest, raw));
    }

    public List<WorkflowTemplateValidationResult.Error> validateDraft(WorkflowTemplate transientTemplate, String authoringDigest) {
        Objects.requireNonNull(transientTemplate, "transientTemplate");
        WorkflowConditionCompiler.requireValidationDigest(authoringDigest);
        try {
            return compile(transientTemplate, WorkflowExpressionCompileMode.VALIDATION, authoringDigest).errors();
        } catch (WorkflowGraphValidationException failure) {
            return List.of(WorkflowTemplateDiagnosticMapper.topology(failure));
        }
    }

    private Compilation compile(WorkflowTemplate template, WorkflowExpressionCompileMode mode, String authoringDigest) {
        CompiledWorkflowGraph graph = topology.compile(template);
        Map<String, WorkflowNodeTemplate> nodes = template.nodes().stream()
                .collect(Collectors.toMap(WorkflowNodeTemplate::nodeKey, node -> node));
        List<WorkflowTemplateValidationResult.Error> errors = new ArrayList<>();
        Map<String, CompiledWorkflowCondition> compiledConditions = new TreeMap<>();
        for (WorkflowNodeTemplate node : template.nodes().stream().sorted(Comparator.comparingInt(WorkflowNodeTemplate::sortNo)
                .thenComparing(WorkflowNodeTemplate::nodeKey)).toList()) {
            if (node.nodeType() != WorkflowNodeType.CONDITION && node.nodeType() != WorkflowNodeType.LOOP) { continue; }
            int index = template.nodes().indexOf(node);
            var inspection = codec.inspectNative(node);
            errors.addAll(WorkflowTemplateDiagnosticMapper.condition(node, index, inspection.problems()));
            if (!inspection.nativeCondition()) {
                errors.add(new WorkflowTemplateValidationResult.Error("WORKFLOW_CONDITION_CONFIG_INVALID",
                        "GRAPH controls require config.condition.schemaVersion 1", node.nodeKey(), null, "condition"));
                continue;
            }
            if (inspection.definition() == null) { continue; }
            try {
                compiledConditions.put(node.nodeKey(), conditions.compile(template, node, graph.outgoingEdges(node.nodeKey()),
                        contracts.require(request(template, node)).inputSchema(), mode, authoringDigest));
            } catch (WorkflowConditionValidationException failure) {
                errors.addAll(WorkflowTemplateDiagnosticMapper.condition(node, index, failure.problems()));
            } catch (WorkflowDataSchemaUnavailableException failure) {
                errors.add(WorkflowTemplateDiagnosticMapper.schemaUnavailable(node.nodeKey(), null, "condition", WorkflowTemplateDiagnosticMapper.conditionRoot(index)));
            } catch (RuntimeException failure) {
                errors.add(WorkflowTemplateDiagnosticMapper.internal(node.nodeKey(), null, "condition", WorkflowTemplateDiagnosticMapper.conditionRoot(index)));
            }
        }
        for (WorkflowNodeTemplate node : template.nodes()) {
            try {
                if (node.nodeType() == WorkflowNodeType.END) {
                    var end = WorkflowEndConfig.parse(node.config());
                    if (end.requiresInputContract()) { end.validateInputContract(contracts.require(request(template, node)).inputSchema()); }
                }
                if (node.nodeType() == WorkflowNodeType.HTTP) {
                    var ports = graph.outgoingEdges(node.nodeKey()).stream().map(WorkflowGraphEdge::sourcePort).toList();
                    if (!ports.contains("success") || !java.util.Set.of("success", "error").containsAll(ports)) {
                        throw new IllegalArgumentException("HTTP requires success and supports an optional error port");
                    }
                }
                if (node.nodeType() == WorkflowNodeType.WAIT) {
                    var wait = io.saasforge.workflow.core.runtime.WorkflowWaitConfig.parse(node.config());
                    var ports = graph.outgoingEdges(node.nodeKey()).stream().map(WorkflowGraphEdge::sourcePort).toList();
                    if (!ports.contains("success") || wait.timeoutPort() != null && !ports.contains(wait.timeoutPort())) {
                        throw new IllegalArgumentException("WAIT must publish its configured completion ports");
                    }
                }
            } catch (WorkflowDataSchemaUnavailableException unavailable) {
                errors.add(WorkflowTemplateDiagnosticMapper.schemaUnavailable(node.nodeKey(), null, "end", null));
            } catch (RuntimeException invalid) {
                errors.add(new WorkflowTemplateValidationResult.Error("WORKFLOW_" + node.nodeType() + "_CONFIG_INVALID",
                        "Workflow node configuration is invalid", node.nodeKey(), null, node.nodeType().name().toLowerCase(java.util.Locale.ROOT)));
            }
        }
        List<WorkflowGraphEdge> edges = template.graphDefinition().edges().stream().sorted(Comparator.comparing(WorkflowGraphEdge::edgeKey)).toList();
        WorkflowGraphDataContractIndex httpMappings = null;
        if (edges.stream().anyMatch(edge -> isHttpMapping(edge, nodes))) {
            try { httpMappings = dataContracts.analyze(template, graph, authoringDigest); }
            catch (RuntimeException unavailable) {
                // Individual HTTP edges below report an unavailable input contract.
            }
        }
        Map<String, WorkflowEdgeInputMapping> compiledMappings = new TreeMap<>();
        for (WorkflowGraphEdge edge : edges) {
            int index = template.graphDefinition().edges().indexOf(edge);
            try {
                if (isHttpMapping(edge, nodes)) {
                    if (httpMappings == null) { throw new WorkflowDataSchemaUnavailableException(); }
                    compiledMappings.put(edge.edgeKey(), mappings.compile(edge,
                            httpMappings.requireEdge(httpMappings.owner(), authoringDigest, edge)));
                } else {
                    compiledMappings.put(edge.edgeKey(), mappings.compile(edge, request(template, nodes.get(edge.sourceNodeKey())),
                            request(template, nodes.get(edge.targetNodeKey()))));
                }
            } catch (WorkflowEdgeInputMappingValidationException failure) {
                errors.addAll(WorkflowTemplateDiagnosticMapper.mapping(edge, index, failure.problems()));
            } catch (WorkflowDataSchemaUnavailableException failure) {
                errors.add(WorkflowTemplateDiagnosticMapper.schemaUnavailable(edge.targetNodeKey(), edge.edgeKey(), "inputMapping", WorkflowTemplateDiagnosticMapper.mappingRoot(index)));
            } catch (RuntimeException failure) {
                errors.add(WorkflowTemplateDiagnosticMapper.internal(edge.targetNodeKey(), edge.edgeKey(), "inputMapping", WorkflowTemplateDiagnosticMapper.mappingRoot(index)));
            }
        }
        return new Compilation(graph, edges, compiledConditions, compiledMappings, List.copyOf(new LinkedHashSet<>(errors)));
    }

    private static boolean isHttpMapping(WorkflowGraphEdge edge, Map<String, WorkflowNodeTemplate> nodes) {
        return !edge.inputMapping().isEmpty()
                && (nodes.get(edge.sourceNodeKey()).nodeType() == WorkflowNodeType.HTTP
                    || nodes.get(edge.targetNodeKey()).nodeType() == WorkflowNodeType.HTTP);
    }

    private WorkflowNodeDataContractRequest request(WorkflowTemplate template, WorkflowNodeTemplate node) {
        return new WorkflowNodeDataContractRequest(template.appId(), template.tenantId(), template.flowCode(), template.version(), node);
    }

    private record Compilation(CompiledWorkflowGraph graph, List<WorkflowGraphEdge> edges,
            Map<String, CompiledWorkflowCondition> conditions, Map<String, WorkflowEdgeInputMapping> mappings,
            List<WorkflowTemplateValidationResult.Error> errors) { }
}
