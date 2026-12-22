package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowNodeTemplate;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable structural view of an authoring graph that is safe enough for local designer analysis.
 */
public final class WorkflowAuthoringGraphView {
    private final WorkflowDataContractOwner owner;
    private final String authoringDigest;
    private final String startNodeKey;
    private final List<String> endNodeKeys;
    private final Map<String, WorkflowNodeTemplate> nodesByKey;
    private final Map<String, List<WorkflowGraphEdge>> outgoingEdges;
    private final Map<String, List<WorkflowGraphEdge>> incomingEdges;

    WorkflowAuthoringGraphView(
            WorkflowDataContractOwner owner,
            String authoringDigest,
            String startNodeKey,
            List<String> endNodeKeys,
            Map<String, WorkflowNodeTemplate> nodesByKey,
            Map<String, List<WorkflowGraphEdge>> outgoingEdges,
            Map<String, List<WorkflowGraphEdge>> incomingEdges
    ) {
        WorkflowDataContractSources.require(owner);
        WorkflowDataContractSources.requireDigest(authoringDigest);
        WorkflowDataContractSources.requireKey(startNodeKey);
        WorkflowDataContractSources.require(endNodeKeys);
        WorkflowDataContractSources.require(nodesByKey);
        WorkflowDataContractSources.require(outgoingEdges);
        WorkflowDataContractSources.require(incomingEdges);
        if (!nodesByKey.containsKey(startNodeKey)
                || !nodesByKey.keySet().equals(outgoingEdges.keySet())
                || !nodesByKey.keySet().equals(incomingEdges.keySet())) {
            throw WorkflowDataContractSources.invalid();
        }
        for (String endNodeKey : endNodeKeys) {
            WorkflowDataContractSources.requireKey(endNodeKey);
            if (!nodesByKey.containsKey(endNodeKey)) {
                throw WorkflowDataContractSources.invalid();
            }
        }
        this.owner = owner;
        this.authoringDigest = authoringDigest;
        this.startNodeKey = startNodeKey;
        this.endNodeKeys = List.copyOf(endNodeKeys);
        this.nodesByKey = copyNodes(nodesByKey);
        this.outgoingEdges = copyEdges(outgoingEdges);
        this.incomingEdges = copyEdges(incomingEdges);
    }

    public WorkflowDataContractOwner owner() {
        return owner;
    }

    public String authoringDigest() {
        return authoringDigest;
    }

    public String startNodeKey() {
        return startNodeKey;
    }

    public List<String> endNodeKeys() {
        return endNodeKeys;
    }

    public Map<String, WorkflowNodeTemplate> nodesByKey() {
        return nodesByKey;
    }

    public Map<String, List<WorkflowGraphEdge>> outgoingEdges() {
        return outgoingEdges;
    }

    public Map<String, List<WorkflowGraphEdge>> incomingEdges() {
        return incomingEdges;
    }

    public List<WorkflowGraphEdge> outgoingEdges(String nodeKey) {
        return outgoingEdges.getOrDefault(nodeKey, List.of());
    }

    public List<WorkflowGraphEdge> incomingEdges(String nodeKey) {
        return incomingEdges.getOrDefault(nodeKey, List.of());
    }

    private Map<String, WorkflowNodeTemplate> copyNodes(Map<String, WorkflowNodeTemplate> value) {
        Map<String, WorkflowNodeTemplate> copied = new LinkedHashMap<>();
        value.forEach((key, node) -> {
            WorkflowDataContractSources.requireKey(key);
            Objects.requireNonNull(node, "node must not be null");
            if (!key.equals(node.nodeKey())) {
                throw WorkflowDataContractSources.invalid();
            }
            copied.put(key, node);
        });
        return Collections.unmodifiableMap(copied);
    }

    private Map<String, List<WorkflowGraphEdge>> copyEdges(Map<String, List<WorkflowGraphEdge>> value) {
        Map<String, List<WorkflowGraphEdge>> copied = new LinkedHashMap<>();
        value.forEach((nodeKey, edges) -> {
            WorkflowDataContractSources.requireKey(nodeKey);
            copied.put(nodeKey, List.copyOf(edges));
        });
        return Collections.unmodifiableMap(copied);
    }
}
