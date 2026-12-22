package io.saasforge.sandbox.autoconfigure;

import io.saasforge.asynctask.adapter.trigger.AsyncJobExecutionRouter;
import io.saasforge.asynctask.adapter.trigger.ExecutorAsyncJobExecutionLane;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobExecutionLane;
import io.saasforge.sandbox.application.SandboxAsyncJobSubmission;
import io.saasforge.sandbox.application.SandboxAsyncJobSubmitter;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SandboxDeliveryAutoConfigurationTest {
    @Test
    void dispatchesPostCommitAndDueJobsThroughTheSameExecutor() {
        AsyncJobService jobs = mock(AsyncJobService.class);
        AsyncJobWorker worker = mock(AsyncJobWorker.class);
        AsyncJob job = job(99L);
        AsyncJob due = job(100L);
        when(jobs.submitOrGet(any())).thenReturn(job);
        when(worker.findRunnableAfter(any(), anyInt())).thenReturn(List.of(due));
        var threads = new ConcurrentHashMap<Long, String>();
        var delivered = new CountDownLatch(2);
        doAnswer(invocation -> {
            threads.put(invocation.getArgument(0), Thread.currentThread().getName());
            delivered.countDown();
            return true;
        }).when(worker).runById(any());
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(SandboxDeliveryAutoConfiguration.class))
                .withUserConfiguration(RouterConfiguration.class)
                .withPropertyValues("saasforge.sandbox.enabled=true")
                .withBean(AsyncJobService.class, () -> jobs).withBean(AsyncJobWorker.class, () -> worker)
                .run(context -> {
                    assertThat(context).hasSingleBean(SandboxAsyncJobSubmitter.class).hasBean("sandboxDeliveryExecutor");
                    var router = context.getBean(AsyncJobExecutionRouter.class);
                    assertThat(router.supportsSpecializedExecution(job)).isTrue();
                    TransactionSynchronizationManager.initSynchronization();
                    try {
                        context.getBean(SandboxAsyncJobSubmitter.class).submit(new SandboxAsyncJobSubmission(
                                new SandboxRuntimeScope(10L, 2L), 1L, 2L, SandboxOperationType.SANDBOX_CREATE,
                                "delivery-2", SandboxAsyncJobSubmission.payloadFor(2L)));
                        verify(worker, never()).runById(any());
                        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
                        verify(worker, timeout(2000)).runById(99L);
                    } finally {
                        TransactionSynchronizationManager.clearSynchronization();
                    }
                    var scheduler = new AsyncJobScheduler(worker, List.of(), router);
                    assertThat(scheduler.runDueJobsWithSummary(1).dispatchedRunnableJobs()).isEqualTo(1);
                    assertThat(delivered.await(2, TimeUnit.SECONDS)).isTrue();
                    assertThat(threads).containsKeys(99L, 100L);
                    assertThat(threads.values()).allMatch(name -> name.startsWith("sandbox-delivery-"));
                });
    }

    @Test
    void retriesRejectedJobsWithoutEnqueuingAnInFlightDuplicate() {
        var queue = new ArrayDeque<Runnable>();
        var lane = new ExecutorAsyncJobExecutionLane(command -> {
            if (!queue.isEmpty()) throw new RejectedExecutionException();
            queue.add(command);
        }, job -> true);
        var completed = new java.util.ArrayList<Long>();
        var first = job(99L);
        var retry = job(100L);
        assertThat(lane.tryExecute(first, () -> completed.add(first.jobId()))).isTrue();
        assertThat(lane.tryExecute(first, () -> completed.add(first.jobId()))).isFalse();
        assertThat(lane.tryExecute(retry, () -> completed.add(retry.jobId()))).isFalse();
        queue.remove().run();
        assertThat(lane.tryExecute(retry, () -> completed.add(retry.jobId()))).isTrue();
        queue.remove().run();
        assertThat(completed).containsExactly(99L, 100L);
    }

    private static AsyncJob job(long id) {
        var job = mock(AsyncJob.class);
        when(job.jobId()).thenReturn(id);
        when(job.jobType()).thenReturn(SandboxAsyncJobSubmission.JOB_TYPE);
        when(job.triggerMode()).thenReturn(AsyncJobTriggerMode.SCHEDULED);
        when(job.nextRunAt()).thenReturn(Instant.EPOCH);
        when(job.createdAt()).thenReturn(Instant.EPOCH);
        return job;
    }

    @Configuration(proxyBeanMethods = false)
    static class RouterConfiguration {
        @Bean
        AsyncJobExecutionRouter executionRouter(ObjectProvider<AsyncJobExecutionLane> lanes) {
            return new AsyncJobExecutionRouter(command -> {
                throw new AssertionError("sandbox delivery must use its execution lane");
            }, () -> lanes.orderedStream().toList());
        }
    }
}
