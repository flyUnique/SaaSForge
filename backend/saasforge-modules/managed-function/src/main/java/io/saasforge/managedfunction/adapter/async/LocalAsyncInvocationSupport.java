package io.saasforge.managedfunction.adapter.async;

import io.saasforge.asynctask.core.AsyncJobInvocationLease;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobLocalExecutionUseCase;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionPayloadValidator;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;

/** Schedules local work; the async-task application boundary owns admission and result persistence. */
public final class LocalAsyncInvocationSupport implements ManagedFunctionService.AsyncInvocationSupport {
    private static final Logger log = LoggerFactory.getLogger(LocalAsyncInvocationSupport.class);
    private final AsyncJobLocalExecutionUseCase completion;
    private final ManagedFunctionPayloadValidator payloads;
    private final Executor executor;

    public LocalAsyncInvocationSupport(AsyncJobLocalExecutionUseCase completion,
            ManagedFunctionPayloadValidator payloads, Executor executor) {
        this.completion = Objects.requireNonNull(completion, "completion must not be null");
        this.payloads = Objects.requireNonNull(payloads, "payloads must not be null");
        this.executor = Objects.requireNonNull(executor, "executor must not be null");
    }

    @Override
    public ManagedFunctionEnvelopeCodec.Writeback createWriteback(ManagedFunctionInvokeCommand command) {
        throw new UnsupportedOperationException("LOCAL async execution does not use writeback");
    }

    @Override
    public void executeLocalAsync(ManagedFunctionInvokeCommand command, FunctionDefinition definition,
            Callable<Map<String, Object>> task) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(task, "task must not be null");
        AsyncJobInvocationLease lease = completion.prepare(parseId(command.tenantId(), "tenantId"),
                parseId(command.appId(), "appId"), parseId(command.jobId(), "jobId"), command.invocationCode());
        Runnable schedule = () -> executor.execute(() -> runTask(lease, definition, task));
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { schedule.run(); }
            });
        } else {
            schedule.run();
        }
    }

    private void runTask(AsyncJobInvocationLease lease, FunctionDefinition definition,
            Callable<Map<String, Object>> task) {
        AsyncJobResult result;
        try {
            Map<String, Object> output = task.call();
            payloads.validateOutput(definition, output);
            result = AsyncJobResult.success(output);
        } catch (Exception exception) {
            result = AsyncJobResult.permanentFailure(exception.getMessage() == null
                    ? exception.getClass().getSimpleName() : exception.getMessage());
        }
        try {
            completion.complete(lease, result);
        } catch (RuntimeException exception) {
            log.warn("localAsyncCompletionRejected tenantId={} sourceAppId={} jobId={} attempt={} errorType={}",
                    lease.tenantId(), lease.sourceAppId(), lease.jobId(), lease.attempt(), exception.getClass().getSimpleName());
        }
    }

    private static Long parseId(String value, String field) {
        return LongValueContract.positiveString(value, field);
    }
}
