package io.saasforge.workflow.core.graph;

public class WorkflowGraphValidationException extends RuntimeException {
    private final WorkflowGraphDiagnostic diagnostic;

    public WorkflowGraphValidationException(String message) {
        this(message, new WorkflowGraphDiagnostic(WorkflowGraphDiagnostic.Kind.GRAPH_INVALID, null, null));
    }

    public WorkflowGraphValidationException(String message, WorkflowGraphDiagnostic diagnostic) {
        super(message);
        this.diagnostic = java.util.Objects.requireNonNull(diagnostic, "diagnostic");
    }

    public final WorkflowGraphDiagnostic diagnostic() { return diagnostic; }
}
