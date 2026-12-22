package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;

import java.util.Objects;

/** A registry's frozen declaration and the same reducer object; not a validated release binding. */
public final class WorkflowDeclaredLoopReducer {
    private final WorkflowLoopReducer reducer;
    private final WorkflowLoopReducerContract contract;
    private final String outputShapeDigest;
    private final String acceptedIterationShapeDigest;

    WorkflowDeclaredLoopReducer(WorkflowLoopReducer reducer, WorkflowLoopReducerContract contract) {
        this.reducer = Objects.requireNonNull(reducer, "reducer must not be null");
        this.contract = Objects.requireNonNull(contract, "contract must not be null");
        WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher();
        this.outputShapeDigest = hasher.valueShapeDigest(contract.outputShape());
        this.acceptedIterationShapeDigest = hasher.valueShapeDigest(contract.acceptedIterationShape());
    }

    public WorkflowLoopReducer reducer() {
        return reducer;
    }

    public WorkflowLoopReducerContract contract() {
        return contract;
    }

    public String outputShapeDigest() {
        return outputShapeDigest;
    }

    public String acceptedIterationShapeDigest() {
        return acceptedIterationShapeDigest;
    }
}
