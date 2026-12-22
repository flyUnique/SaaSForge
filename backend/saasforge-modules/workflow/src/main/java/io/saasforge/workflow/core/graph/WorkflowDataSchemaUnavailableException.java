package io.saasforge.workflow.core.graph;

public final class WorkflowDataSchemaUnavailableException extends RuntimeException {

    public WorkflowDataSchemaUnavailableException() {
        super("Workflow data schema is unavailable", null, false, false);
    }

    public String code() {
        return "WORKFLOW_DATA_SCHEMA_UNAVAILABLE";
    }
}
