package io.saasforge.workflow.adapter.transaction;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.workflow.port.WorkflowTemplateLifecycleTransactionGuard;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class SpringWorkflowTemplateLifecycleTransactionGuard implements WorkflowTemplateLifecycleTransactionGuard {
    @Override
    public void requireReadCommittedTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !Integer.valueOf(TransactionDefinition.ISOLATION_READ_COMMITTED)
                        .equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())) {
            throw new ApplicationException(ErrorType.CONFLICT, "WORKFLOW_TEMPLATE_LIFECYCLE_TRANSACTION_UNSUPPORTED",
                    "Workflow template lifecycle requires a read-committed transaction");
        }
    }
}
