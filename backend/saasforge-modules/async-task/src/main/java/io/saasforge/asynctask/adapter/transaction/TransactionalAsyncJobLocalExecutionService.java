package io.saasforge.asynctask.adapter.transaction;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobInvocationLease;
import io.saasforge.asynctask.core.AsyncJobCompletionHookException;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.port.AsyncJobLocalExecutionUseCase;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.util.Objects;

/** Local execution uses the same processor, fencing and persistence boundary as remote writeback. */
public final class TransactionalAsyncJobLocalExecutionService implements AsyncJobLocalExecutionUseCase {
    private final AsyncJobResultWritebackProcessor processor;
    private final Clock clock;
    private final TransactionTemplate transactions;

    public TransactionalAsyncJobLocalExecutionService(AsyncJobResultWritebackProcessor processor, Clock clock,
            TransactionTemplate transactions) {
        this.processor = Objects.requireNonNull(processor, "processor must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
    }

    @Override
    public AsyncJobInvocationLease prepare(Long tenantId, Long sourceAppId, Long jobId, String invocationCode) {
        return Objects.requireNonNull(transactions.execute(status -> processor.prepareLocalExecution(
                tenantId, sourceAppId, jobId, invocationCode, clock.instant())));
    }

    @Override
    public AsyncJob complete(AsyncJobInvocationLease lease, AsyncJobResult result) {
        boolean joinedTransaction = TransactionSynchronizationManager.isActualTransactionActive();
        try {
            return completeInTransaction(lease, result);
        } catch (AsyncJobCompletionHookException exception) {
            if (joinedTransaction) {
                throw exception;
            }
            // The first transaction rolled back both the state CAS and Hook-owned writes.
            // As in the Worker, use the existing failure transition and retry budget.
            return completeInTransaction(lease, AsyncJobResult.failure(exception.getMessage() == null
                    ? "ASYNC_JOB_COMPLETION_HOOK_FAILED" : exception.getMessage()));
        }
    }

    private AsyncJob completeInTransaction(AsyncJobInvocationLease lease, AsyncJobResult result) {
        return Objects.requireNonNull(transactions.execute(status -> processor.completeLocalExecution(
                lease, result, clock.instant())));
    }
}
