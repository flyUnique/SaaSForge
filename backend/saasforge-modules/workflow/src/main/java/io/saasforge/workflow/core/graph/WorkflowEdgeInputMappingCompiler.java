package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.port.graph.WorkflowNodeDataContractProvider;

import java.util.List;
import java.util.Objects;

public final class WorkflowEdgeInputMappingCompiler {

    private final WorkflowNodeDataContractResolver resolver;

    public WorkflowEdgeInputMappingCompiler(WorkflowNodeDataContractResolver resolver) {
        this.resolver = Objects.requireNonNull(resolver, "resolver must not be null");
    }

    public WorkflowEdgeInputMappingCompiler(List<? extends WorkflowNodeDataContractProvider> providers) {
        this(new WorkflowNodeDataContractResolver(providers));
    }

    public WorkflowEdgeInputMapping compile(
            WorkflowGraphEdge edge,
            WorkflowNodeDataContractRequest sourceRequest,
            WorkflowNodeDataContractRequest targetRequest
    ) {
        Objects.requireNonNull(edge, "edge must not be null");
        requireContext(edge, sourceRequest, targetRequest);
        if (edge.inputMapping().isEmpty()) {
            return WorkflowEdgeInputMapping.passthrough();
        }
        List<WorkflowInputMappingRules.AuthorEntry> authorEntries = WorkflowInputMappingRules.parseAuthorEntries(edge.inputMapping());
        WorkflowNodeDataContract source = resolver.require(sourceRequest);
        WorkflowDataSchema sourceSchema = source.outputSchemasByPort().get(edge.sourcePort());
        if (sourceSchema == null) {
            throw new WorkflowDataSchemaUnavailableException();
        }
        WorkflowDataSchema targetSchema = resolver.require(targetRequest).inputSchema();
        return WorkflowInputMappingRules.compileSchemas(authorEntries, WorkflowInputMappingRules.flat(sourceSchema, targetSchema));
    }

    private static void requireContext(
            WorkflowGraphEdge edge,
            WorkflowNodeDataContractRequest source,
            WorkflowNodeDataContractRequest target
    ) {
        Objects.requireNonNull(source, "sourceRequest must not be null");
        Objects.requireNonNull(target, "targetRequest must not be null");
        if (!source.appId().equals(target.appId())
                || !Objects.equals(source.tenantId(), target.tenantId())
                || !source.flowCode().equals(target.flowCode())
                || source.templateVersion() != target.templateVersion()
                || !source.node().nodeKey().equals(edge.sourceNodeKey())
                || !target.node().nodeKey().equals(edge.targetNodeKey())) {
            throw new IllegalArgumentException("edge and requests must share scope and node keys");
        }
    }

    public WorkflowEdgeInputMapping compile(WorkflowGraphEdge edge, WorkflowResolvedEdgeContracts contracts) {
        WorkflowDataContractSources.require(edge); WorkflowDataContractSources.require(contracts);
        if (!edge.equals(contracts.edge())) throw WorkflowDataContractSources.invalid();
        new WorkflowResolvedEdgeContracts(contracts.owner(), contracts.authoringDigest(), edge, contracts.source(), contracts.target());
        WorkflowDataContractSnapshot source = contracts.source();
        WorkflowDataContractSnapshot target = contracts.target();
        if (!target.derivation().inputContractIds().equals(List.of(source.contractKey()))) throw WorkflowDataContractSources.invalid();
        if (edge.inputMapping().isEmpty()) {
            if (target.derivation().kind() != WorkflowDataContractDerivation.Kind.PASSTHROUGH
                    || !source.shape().equals(target.shape()) || !source.limits().equals(target.limits())
                    || target.versionInput().directMappingSemantics() != null) throw WorkflowDataContractSources.invalid();
            return WorkflowEdgeInputMapping.passthrough();
        }
        if (target.derivation().kind() != WorkflowDataContractDerivation.Kind.MAPPING
                || !edge.edgeKey().equals(target.derivation().mappingEdgeKey())
                || !WorkflowDataLimits.nativeMaximums().equals(target.limits())
                || !edge.inputMapping().equals(target.versionInput().directMappingSemantics())) throw WorkflowDataContractSources.invalid();
        var authors = WorkflowInputMappingRules.parseAuthorEntries(edge.inputMapping());
        return WorkflowInputMappingRules.compileSchemas(authors, WorkflowInputMappingRules.tree(source.shape(), target.shape(), authors));
    }

}
