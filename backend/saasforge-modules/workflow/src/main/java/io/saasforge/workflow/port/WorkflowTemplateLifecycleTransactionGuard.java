package io.saasforge.workflow.port;

/** Shared lifecycle boundary for archive and the separately implemented start locking query. */
public interface WorkflowTemplateLifecycleTransactionGuard {
    void requireReadCommittedTransaction();
}
