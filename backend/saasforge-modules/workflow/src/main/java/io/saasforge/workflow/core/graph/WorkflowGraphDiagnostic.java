package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.condition.WorkflowConditionValues;

import java.util.Objects;

/** Closed topology facts; exception prose is never a diagnostic source. */
public record WorkflowGraphDiagnostic(Kind kind, String nodeKey, String edgeKey) {
    public WorkflowGraphDiagnostic {
        Objects.requireNonNull(kind, "kind");
        nodeKey = safeIdentity(nodeKey);
        edgeKey = safeIdentity(edgeKey);
    }

    public static String safeIdentity(String key) {
        try { return WorkflowConditionValues.key(key); }
        catch (IllegalArgumentException ignored) { return null; }
    }

    public enum Kind {
        GRAPH_INVALID("Workflow graph is invalid", "graphDefinition"),
        FLOW_MODE_INVALID("Only GRAPH workflow templates can be graph-compiled", "flowMode"),
        NODES_EMPTY("GRAPH workflow template must contain nodes", "nodes"),
        NODE_KEY_DUPLICATE("GRAPH workflow node keys must be unique", "nodeKey"),
        NODE_TYPE_DISABLED("Workflow node type is not enabled", "nodeType"),
        LOOP_CONFIG_INVALID("Workflow LOOP configuration is invalid", "config"),
        START_COUNT_INVALID("GRAPH workflow must contain exactly one START", "nodes"),
        END_MISSING("GRAPH workflow must contain at least one END", "nodes"),
        EDGE_KEY_DUPLICATE("GRAPH workflow edge keys must be unique", "edgeKey"),
        EDGE_SOURCE_INVALID("GRAPH workflow edge source node is unavailable", "sourceNodeKey"),
        EDGE_TARGET_INVALID("GRAPH workflow edge target node is unavailable", "targetNodeKey"),
        MULTIPLE_INCOMING_INVALID("GRAPH workflow multiple incoming edges must target JOIN or LOOP", "edges"),
        JOIN_CONFIG_INVALID("Workflow JOIN configuration is invalid", "config"),
        APPROVAL_CONFIG_INVALID("Workflow APPROVAL configuration is invalid", "config"),
        LOOP_PORTS_INVALID("LOOP must publish body and done ports", "sourcePort"),
        NODE_UNREACHABLE("GRAPH workflow contains unreachable nodes", "nodes"),
        PLAIN_CYCLE("GRAPH workflow contains a cycle without explicit LOOP scope", "edges");

        private final String message;
        private final String field;
        Kind(String message, String field) { this.message = message; this.field = field; }
        public String message() { return message; }
        public String field() { return field; }
    }
}
