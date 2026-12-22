package io.saasforge.workflow.adapter.transaction;

import io.saasforge.workflow.port.WorkflowRuntimeTransactions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

public final class SpringWorkflowRuntimeTransactions implements WorkflowRuntimeTransactions {
    private final TransactionTemplate transaction;

    public SpringWorkflowRuntimeTransactions(PlatformTransactionManager manager) {
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override public <T> T required(Supplier<T> work) {
        return transaction.execute(status -> work.get());
    }

    @Override public void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Workflow external execution requires a transaction-free caller");
        }
    }
}
