package io.saasforge.asynctask.autoconfigure;

import io.saasforge.asynctask.adapter.memory.InMemoryAsyncJobRepository;
import io.saasforge.asynctask.adapter.trigger.AsyncJobWakeupTimer;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobScheduler;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.support.ManualAsyncJobTime;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class AsyncJobThreadWakeupContextTest {
    @Test
    void wakeupTimerDoesNotReplaceTheBootTaskScheduler() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                        AsyncTaskRuntimeAutoConfiguration.class,
                        org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration.class))
                .withUserConfiguration(SchedulingEnabled.class)
                .withBean(AsyncJobRepository.class, InMemoryAsyncJobRepository::new)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(org.springframework.scheduling.TaskScheduler.class);
                    assertThat(context).doesNotHaveBean(ScheduledExecutorService.class);
                });
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @org.springframework.scheduling.annotation.EnableScheduling
    static class SchedulingEnabled { }

    @Test
    void resumesAThreadJobAtItsDueTimeUntilCompleteWithoutScanning() {
        var time = new ManualAsyncJobTime();
        var repository = new InMemoryAsyncJobRepository();
        var ready = new ArrayDeque<Runnable>();
        var executions = new AtomicInteger();
        var handler = new AsyncJobHandler() {
            @Override public String jobType() { return "continuation"; }
            @Override public AsyncJobResult handle(AsyncJob job) {
                return executions.incrementAndGet() < 3
                        ? AsyncJobResult.rescheduleAtPreservingRetryBudget(time.instant().plusSeconds(2), Map.of())
                        : AsyncJobResult.success(Map.of("value", "ready"));
            }
        };
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AsyncTaskRuntimeAutoConfiguration.class))
                .withBean(Clock.class, () -> time)
                .withBean(AsyncJobRepository.class, () -> repository)
                .withBean(AsyncJobHandler.class, () -> handler)
                .withBean("asyncJobTriggerExecutor", Executor.class, () -> ready::add)
                .withBean(AsyncJobWakeupTimer.class, () -> new AsyncJobWakeupTimer(time.scheduler()))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var job = context.getBean(AsyncJobService.class).submit(new SubmitAsyncJobCommand(7L, 11L,
                            "continuation", "test", "1", Map.of(), 1, "thread-continuation", AsyncJobTriggerMode.THREAD, 0, Duration.ofMinutes(1)));
                    drain(ready);
                    assertThat(executions).hasValue(1);
                    assertThat(repository.findById(job.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.PENDING);
                    time.advanceSeconds(1); time.runDueTasks(); drain(ready);
                    assertThat(executions).hasValue(1);
                    time.advanceSeconds(1); time.runDueTasks(); drain(ready);
                    assertThat(executions).hasValue(2);
                    time.advanceSeconds(2); time.runDueTasks(); drain(ready);
                    assertThat(executions).hasValue(3);
                    assertThat(repository.findById(job.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
                    assertThat(time.pendingCount()).isZero();
                });
    }
    private static void drain(ArrayDeque<Runnable> ready) {
        while (!ready.isEmpty()) ready.removeFirst().run();
    }

    @Test
    void aRejectedWakeupStaysPendingAndTheScannerCanRecoverIt() {
        var time = new ManualAsyncJobTime(); var repository = new InMemoryAsyncJobRepository();
        var ready = new ArrayDeque<Runnable>(); var executions = new AtomicInteger();
        var handler = handler(job -> executions.incrementAndGet() == 1
                ? AsyncJobResult.rescheduleAtPreservingRetryBudget(time.instant().plusSeconds(2), Map.of())
                : AsyncJobResult.success(Map.of()));
        runtime(time, repository, handler, ready).run(context -> {
            time.rejectSchedules();
            var job = context.getBean(AsyncJobService.class).submit(command(time, 11, "rejection", 0));
            drain(ready);
            var pending = repository.findById(job.jobId()).orElseThrow();
            assertThat(pending.status()).isEqualTo(AsyncJobStatus.PENDING); assertThat(pending.lastError()).isNull();
            time.advanceSeconds(2); context.getBean(AsyncJobScheduler.class).runDueJobs(10); drain(ready);
            assertThat(repository.findById(job.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
            assertThat(executions).hasValue(2);
        });
    }

    @Test
    void cancellingADelayedJobFreesTheBoundedWakeupSlot() {
        var time = new ManualAsyncJobTime(); var repository = new InMemoryAsyncJobRepository();
        var ready = new ArrayDeque<Runnable>(); var executions = new AtomicInteger();
        runtime(time, repository, handler(job -> { executions.incrementAndGet(); return AsyncJobResult.success(Map.of()); }), ready)
                .withPropertyValues("saasforge.async-task.trigger-executor.queue-capacity=1").run(context -> {
                    var service = context.getBean(AsyncJobService.class);
                    var old = service.submit(command(time, 11, "cancelled", 86400));
                    assertThat(time.pendingCount()).isEqualTo(1);
                    context.getBean(AsyncJobControlService.class).cancel(7L, 11L, old.jobId());
                    assertThat(time.pendingCount()).isZero();
                    var next = service.submit(command(time, 22, "next", 2));
                    time.advanceSeconds(2); time.runDueTasks(); drain(ready);
                    assertThat(executions).hasValue(1);
                    assertThat(repository.findById(old.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.CANCELLED);
                    assertThat(repository.findById(next.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
                });
    }

    @Test
    void delayedJobsKeepTheirPersistedAppScopesSeparate() {
        var time = new ManualAsyncJobTime(); var repository = new InMemoryAsyncJobRepository(); var ready = new ArrayDeque<Runnable>();
        var apps = new java.util.ArrayList<Long>();
        runtime(time, repository, handler(job -> { apps.add(job.sourceAppId()); return AsyncJobResult.success(Map.of()); }), ready).run(context -> {
            var service = context.getBean(AsyncJobService.class);
            var first = service.submit(command(time, 11, "app-one", 2)); var second = service.submit(command(time, 22, "app-two", 3));
            assertThat(ready).isEmpty();
            time.advanceSeconds(2); time.runDueTasks(); drain(ready);
            assertThat(apps).containsExactly(11L);
            assertThat(repository.findById(second.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.PENDING);
            time.advanceSeconds(1); time.runDueTasks(); drain(ready);
            assertThat(apps).containsExactly(11L, 22L);
            assertThat(repository.findById(first.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        });
    }

    @Test
    void aScannerCannotClaimTheJobAlreadyClaimedByItsTimer() throws Exception {
        var time = new ManualAsyncJobTime(); var repository = new InMemoryAsyncJobRepository(); var ready = new ArrayDeque<Runnable>();
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1); var executions = new AtomicInteger();
        var handler = handler(job -> {
            executions.incrementAndGet(); entered.countDown();
            try { if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Claim test did not release handler"); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
            return AsyncJobResult.success(Map.of());
        });
        runtime(time, repository, handler, ready).run(context -> {
            var job = context.getBean(AsyncJobService.class).submit(command(time, 11, "race", 2));
            time.advanceSeconds(2); time.runDueTasks();
            try (var executor = Executors.newSingleThreadExecutor()) {
                var running = executor.submit(ready.removeFirst());
                try {
                    assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                    assertThat(context.getBean(AsyncJobWorker.class).runById(job.jobId())).isFalse();
                } finally { release.countDown(); }
                running.get(5, TimeUnit.SECONDS);
            }
            assertThat(executions).hasValue(1);
            assertThat(repository.findById(job.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        });
    }

    @Test
    void timerUsesTheApplicationLoaderWithoutInheritingCallerThreadState() {
        var caller = new InheritableThreadLocal<String>(); caller.set("caller-only");
        var timer = new AtomicReference<ScheduledExecutorService>();
        try {
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AsyncTaskRuntimeAutoConfiguration.class))
                    .withBean(AsyncJobRepository.class, InMemoryAsyncJobRepository::new).run(context -> {
                        assertThat(context).doesNotHaveBean(org.springframework.scheduling.TaskScheduler.class);
                        var executor = context.getBean(AsyncJobWakeupTimer.class).executor(); timer.set(executor);
                        var observed = executor.submit(() -> new Object[]{caller.get(), Thread.currentThread().getContextClassLoader()})
                                .get(5, TimeUnit.SECONDS);
                        assertThat(observed[0]).isNull(); assertThat(observed[1]).isSameAs(context.getClassLoader());
                    });
            assertThat(timer.get().isShutdown()).isTrue();
        } finally { caller.remove(); }
    }

    private static ApplicationContextRunner runtime(ManualAsyncJobTime time, InMemoryAsyncJobRepository repository,
            AsyncJobHandler handler, ArrayDeque<Runnable> ready) {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AsyncTaskRuntimeAutoConfiguration.class))
                .withBean(Clock.class, () -> time).withBean(AsyncJobRepository.class, () -> repository)
                .withBean(AsyncJobHandler.class, () -> handler).withBean("asyncJobTriggerExecutor", Executor.class, () -> ready::add)
                .withBean(AsyncJobWakeupTimer.class, () -> new AsyncJobWakeupTimer(time.scheduler()));
    }
    private static AsyncJobHandler handler(java.util.function.Function<AsyncJob, AsyncJobResult> action) {
        return new AsyncJobHandler() {
            @Override public String jobType() { return "continuation"; }
            @Override public AsyncJobResult handle(AsyncJob job) { return action.apply(job); }
        };
    }
    private static SubmitAsyncJobCommand command(ManualAsyncJobTime time, long app, String key, int delay) {
        return new SubmitAsyncJobCommand(7L, app, "continuation", "test", key, Map.of(), 1, key,
                AsyncJobTriggerMode.THREAD, 0, Duration.ofDays(2), time.instant().plusSeconds(delay));
    }
}
