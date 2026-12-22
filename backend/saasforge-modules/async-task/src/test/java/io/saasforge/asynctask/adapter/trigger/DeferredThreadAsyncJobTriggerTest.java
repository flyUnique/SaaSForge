package io.saasforge.asynctask.adapter.trigger;

import io.saasforge.asynctask.adapter.memory.InMemoryAsyncJobRepository;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.asynctask.support.ManualAsyncJobTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class DeferredThreadAsyncJobTriggerTest {
    @Test
    void duplicateAndOutOfOrderHintsCannotReplaceTheNewerDueTime() {
        var time = new ManualAsyncJobTime(); var executed = new ArrayList<Long>();
        try (var trigger = trigger(time, 2, job -> executed.add(job.jobId()))) {
            var current = job(time, 9001, 11, 2); var repository = new InMemoryAsyncJobRepository();
            repository.insert(current); var old = repository.findById(9001L).orElseThrow();
            trigger.trigger(old); trigger.trigger(old);
            assertThat(time.pendingCount()).isEqualTo(1);
            var staleCallback = time.callbacks().getFirst();
            time.advanceSeconds(2); current.markRunning(time.instant());
            transition(time).apply(current, AsyncJobResult.rescheduleAtPreservingRetryBudget(time.instant().plusSeconds(4), Map.of()));
            trigger.trigger(current); trigger.trigger(old);
            staleCallback.run();
            assertThat(executed).isEmpty();
            assertThat(time.pendingCount()).isEqualTo(1);
            old.requestCancellation(time.instant()); trigger.cancel(old);
            assertThat(time.pendingCount()).isEqualTo(1);
            time.advanceSeconds(3); time.runDueTasks(); assertThat(executed).isEmpty();
            time.advanceSeconds(1); time.runDueTasks(); assertThat(executed).containsExactly(9001L);
        }
    }

    @Test
    void cancellationEvictsAFarFutureHintAndFreesCapacity() {
        var time = new ManualAsyncJobTime(); var executed = new ArrayList<Long>();
        try (var trigger = trigger(time, 1, job -> executed.add(job.jobId()))) {
            var first = job(time, 9001, 11, 86400); var second = job(time, 9002, 22, 2);
            trigger.trigger(first); var stale = time.callbacks().getFirst(); trigger.trigger(second);
            assertThat(time.pendingCount()).isEqualTo(1);
            assertThat(second.status()).isEqualTo(AsyncJobStatus.PENDING);
            first.requestCancellation(time.instant());
            new AsyncJobThreadRescheduleHook(() -> trigger, () -> trigger).onCancelled(first);
            assertThat(time.pendingCount()).isZero();
            trigger.trigger(second); stale.run();
            time.advanceSeconds(2); time.runDueTasks();
            assertThat(executed).containsExactly(9002L);
        }
    }

    @Test
    void timerAndExecutionRejectionLeaveTheDurableJobEligibleForScanning() {
        var time = new ManualAsyncJobTime();
        try (var trigger = trigger(time, 1, job -> { throw new RejectedExecutionException("Controlled lane rejection"); })) {
            var job = job(time, 9001, 11, 2); trigger.trigger(job);
            time.advanceSeconds(2);
            assertThatCode(time::runDueTasks).doesNotThrowAnyException();
            assertThat(job.runnableAt(time.instant())).isTrue();
            assertThat(job.status()).isEqualTo(AsyncJobStatus.PENDING);
            var next = job(time, 9002, 22, 2); time.rejectSchedules();
            assertThatCode(() -> trigger.trigger(next)).doesNotThrowAnyException();
            assertThat(next.status()).isEqualTo(AsyncJobStatus.PENDING);
            assertThat(time.pendingCount()).isZero();
        }
    }

    @Test
    void outerTransactionWrapperRegistersHintsOnlyAfterCommit() {
        var time = new ManualAsyncJobTime(); var executed = new ArrayList<Long>();
        try (var trigger = trigger(time, 2, job -> executed.add(job.jobId()))) {
            var outer = new SpringTransactionAwareAsyncJobTrigger(trigger);
            TransactionSynchronizationManager.initSynchronization();
            try {
                outer.trigger(job(time, 9001, 11, 2));
                assertThat(time.pendingCount()).isZero();
                TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
            } finally { TransactionSynchronizationManager.clearSynchronization(); }
            assertThat(time.pendingCount()).isZero();
            TransactionSynchronizationManager.initSynchronization();
            try {
                outer.trigger(job(time, 9002, 22, 2));
                assertThat(time.pendingCount()).isZero();
                TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
                assertThat(time.pendingCount()).isEqualTo(1);
            } finally { TransactionSynchronizationManager.clearSynchronization(); }
            time.advanceSeconds(2); time.runDueTasks(); assertThat(executed).containsExactly(9002L);
        }
    }

    @Test
    void rejectionInAfterCommitDoesNotEscapeTheCallback() {
        var time = new ManualAsyncJobTime();
        try (var trigger = trigger(time, 1, job -> { throw new RejectedExecutionException("Controlled rejection"); })) {
            var outer = new SpringTransactionAwareAsyncJobTrigger(trigger);
            TransactionSynchronizationManager.initSynchronization();
            try {
                outer.trigger(job(time, 9001, 11, 2)); time.rejectSchedules();
                assertThatCode(() -> TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit))
                        .doesNotThrowAnyException();
                assertThat(time.pendingCount()).isZero();
            } finally { TransactionSynchronizationManager.clearSynchronization(); }
        }
    }

    @Test
    void closeCancelsHintsAndLateCallbacksDoNotDispatch() {
        var time = new ManualAsyncJobTime(); var executed = new ArrayList<Long>();
        var trigger = trigger(time, 1, job -> executed.add(job.jobId()));
        trigger.trigger(job(time, 9001, 11, 2)); var callback = time.callbacks().getFirst();
        trigger.close(); callback.run(); trigger.trigger(job(time, 9002, 22, 0));
        assertThat(time.pendingCount()).isZero(); assertThat(executed).isEmpty();
    }

    @Test
    void scheduledAndManualJobsKeepTheirOriginalTriggerSemantics() {
        var time = new ManualAsyncJobTime(); var executed = new ArrayList<Long>();
        try (var trigger = trigger(time, 1, job -> executed.add(job.jobId()))) {
            for (var mode : List.of(AsyncJobTriggerMode.SCHEDULED, AsyncJobTriggerMode.MANUAL)) {
                var command = new SubmitAsyncJobCommand(7L, 11L, "continuation", "test", "1", Map.of(), 1,
                        "job-" + mode, mode, 0, Duration.ofMinutes(1));
                trigger.trigger(AsyncJob.create(command, 9001L, AsyncJobRequester.system(), "trace", time.instant()));
            }
            assertThat(time.pendingCount()).isZero(); assertThat(executed).isEmpty();
        }
    }

    private static DeferredThreadAsyncJobTrigger trigger(ManualAsyncJobTime time, int capacity, Consumer<AsyncJob> action) {
        return new DeferredThreadAsyncJobTrigger(new AsyncJobTrigger() {
            @Override public boolean supports(AsyncJobTriggerMode mode) { return mode == AsyncJobTriggerMode.THREAD; }
            @Override public void trigger(AsyncJob job) { action.accept(job); }
        }, time.scheduler(), time, capacity);
    }
    private static AsyncJob job(ManualAsyncJobTime time, long id, long app, int delay) {
        var command = new SubmitAsyncJobCommand(7L, app, "continuation", "test", Long.toString(id), Map.of(), 1,
                "job-" + id, AsyncJobTriggerMode.THREAD, 0, Duration.ofDays(2), time.instant().plusSeconds(delay));
        return AsyncJob.create(command, id, AsyncJobRequester.system(), "trace", time.instant());
    }
    private static AsyncJobResultTransitionService transition(ManualAsyncJobTime time) {
        return new AsyncJobResultTransitionService(time, Duration.ofSeconds(10), AsyncHookDispatcher.noop());
    }
}
