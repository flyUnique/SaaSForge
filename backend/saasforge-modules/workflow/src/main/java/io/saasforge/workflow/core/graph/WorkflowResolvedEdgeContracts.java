package io.saasforge.workflow.core.graph;

/** Exact source-port/edge-arrival pair; contains metadata, not runtime loader authority. */
public final class WorkflowResolvedEdgeContracts {
    private final WorkflowDataContractOwner owner;
    private final String authoringDigest;
    private final WorkflowGraphEdge edge;
    private final WorkflowDataContractSnapshot source;
    private final WorkflowDataContractSnapshot target;

    WorkflowResolvedEdgeContracts(WorkflowDataContractOwner owner, String authoringDigest, WorkflowGraphEdge edge,
                                 WorkflowDataContractSnapshot source, WorkflowDataContractSnapshot target) {
        WorkflowDataContractSources.require(owner); WorkflowDataContractSources.requireDigest(authoringDigest);
        WorkflowDataContractSources.require(edge); WorkflowDataContractSources.require(source); WorkflowDataContractSources.require(target);
        if (!source.contractKey().equals(WorkflowDataContractSlots.port(edge.sourceNodeKey(), edge.sourcePort()))
                || !target.contractKey().equals(WorkflowDataContractSlots.arrival(edge.edgeKey()))
                || !authoringDigest.equals(source.versionInput().authoringDigest())
                || !authoringDigest.equals(target.versionInput().authoringDigest())) throw WorkflowDataContractSources.invalid();
        this.owner = owner;
        this.authoringDigest = authoringDigest;
        this.edge = edge;
        this.source = source;
        this.target = target;
    }

    public WorkflowDataContractOwner owner() { return owner; }
    public String authoringDigest() { return authoringDigest; }
    public WorkflowGraphEdge edge() { return edge; }
    public WorkflowDataContractSnapshot source() { return source; }
    public WorkflowDataContractSnapshot target() { return target; }
}
