package io.saasforge.workflow.adapter.transaction;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.workflow.port.WorkflowTemplateCompilationGuard;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class SpringWorkflowTemplateCompilationGuard implements WorkflowTemplateCompilationGuard {
    @Override
    public void requireNoActiveTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new ApplicationException(ErrorType.CONFLICT, "WORKFLOW_TEMPLATE_COMPILATION_TRANSACTION_ACTIVE",
                    "Workflow template compilation must run outside a transaction");
        }
    }
}
