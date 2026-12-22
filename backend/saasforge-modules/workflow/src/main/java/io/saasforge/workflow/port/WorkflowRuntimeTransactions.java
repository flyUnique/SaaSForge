package io.saasforge.workflow.port;

import java.util.function.Supplier;

/** Runtime mutation boundaries. External execution must never inherit a caller transaction. */
public interface WorkflowRuntimeTransactions {
    <T> T required(Supplier<T> work);

    void requireNoTransaction();

    static WorkflowRuntimeTransactions direct() {
        return new WorkflowRuntimeTransactions() {
            @Override public <T> T required(Supplier<T> work) { return work.get(); }
            @Override public void requireNoTransaction() { }
        };
    }
}
