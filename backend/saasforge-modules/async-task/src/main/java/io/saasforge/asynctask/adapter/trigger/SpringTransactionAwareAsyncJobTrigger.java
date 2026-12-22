package io.saasforge.asynctask.adapter.trigger;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Objects;

public final class SpringTransactionAwareAsyncJobTrigger implements AsyncJobTrigger {

    private final AsyncJobTrigger delegate;

    public SpringTransactionAwareAsyncJobTrigger(AsyncJobTrigger delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
    }

    @Override
    public boolean supports(AsyncJobTriggerMode mode) {
        return delegate.supports(mode);
    }

    @Override public void prepare(io.saasforge.asynctask.core.AsyncJobAdmission admission) {
        requireSupported(Objects.requireNonNull(admission).job().triggerMode());
        delegate.prepare(admission);
    }

    @Override
    public void trigger(AsyncJob job) {
        requireSupported(Objects.requireNonNull(job, "job must not be null").triggerMode());
        // MQ admits a durable publication intent here; its adapter defers Broker I/O until commit.
        if (job.triggerMode() == AsyncJobTriggerMode.MQ
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            delegate.trigger(job);
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                delegate.trigger(job);
            }
        });
    }
}
