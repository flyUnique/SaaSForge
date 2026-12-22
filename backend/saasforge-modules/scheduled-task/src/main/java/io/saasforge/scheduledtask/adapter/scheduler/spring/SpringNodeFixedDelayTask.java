package io.saasforge.scheduledtask.adapter.scheduler.spring;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.scheduling.TaskScheduler;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;

/** Fixed-delay infrastructure work owned by the current process. */
public final class SpringNodeFixedDelayTask implements InitializingBean, DisposableBean {

    private final TaskScheduler scheduler;
    private final Runnable task;
    private final Duration fixedDelay;
    private final Duration initialDelay;
    private ScheduledFuture<?> future;

    public SpringNodeFixedDelayTask(TaskScheduler scheduler, Runnable task, Duration fixedDelay) {
        this(scheduler, task, fixedDelay, Duration.ZERO);
    }

    public SpringNodeFixedDelayTask(TaskScheduler scheduler, Runnable task, Duration fixedDelay, Duration initialDelay) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler must not be null");
        this.task = Objects.requireNonNull(task, "task must not be null");
        this.fixedDelay = Objects.requireNonNull(fixedDelay, "fixedDelay must not be null");
        this.initialDelay = Objects.requireNonNull(initialDelay, "initialDelay must not be null");
        if (fixedDelay.isNegative() || fixedDelay.isZero()) {
            throw new IllegalArgumentException("fixedDelay must be positive");
        }
        if (initialDelay.isNegative()) {
            throw new IllegalArgumentException("initialDelay must not be negative");
        }
    }

    @Override
    public void afterPropertiesSet() {
        start();
    }

    public synchronized void start() {
        if (future != null) {
            return;
        }
        future = Objects.requireNonNull(initialDelay.isZero()
                        ? scheduler.scheduleWithFixedDelay(task, fixedDelay)
                        : scheduler.scheduleWithFixedDelay(task, scheduler.getClock().instant().plus(initialDelay), fixedDelay),
                "taskScheduler must return a scheduled future");
    }

    @Override
    public synchronized void destroy() {
        if (future != null) {
            future.cancel(false);
            future = null;
        }
    }
}
