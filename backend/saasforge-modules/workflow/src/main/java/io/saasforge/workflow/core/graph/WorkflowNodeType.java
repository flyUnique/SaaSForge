package io.saasforge.workflow.core.graph;

public enum WorkflowNodeType {
    START,
    END,
    FORM,
    CONDITION,
    FORK,
    JOIN,
    LOOP,
    WAIT,
    APPROVAL,
    TOOL,
    AGENT,
    SANDBOX,
    HTTP,
    SUB_WORKFLOW
}
