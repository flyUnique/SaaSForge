package io.saasforge.scheduledtask.adapter.scheduler.spring;

import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.scheduling.TaskScheduler;

import java.time.Duration;
import java.util.Objects;

public final class ScheduledTaskSpringRegistryReconciler implements ApplicationListener<ContextRefreshedEvent>, DisposableBean {

    private final ScheduledTaskScheduleRepository schedules;
    private final SpringScheduledTaskSchedulerAdapter adapter;
    private final SpringNodeFixedDelayTask periodicReconciliation;
    private final boolean autoStart;

    public ScheduledTaskSpringRegistryReconciler(
            ScheduledTaskScheduleRepository schedules,
            SpringScheduledTaskSchedulerAdapter adapter,
            TaskScheduler scheduler,
            Duration interval,
            boolean autoStart
    ) {
        this.schedules = Objects.requireNonNull(schedules, "schedules must not be null");
        this.adapter = Objects.requireNonNull(adapter, "adapter must not be null");
        this.periodicReconciliation = new SpringNodeFixedDelayTask(scheduler, this::reconcile, interval, interval);
        this.autoStart = autoStart;
    }

    @Override
    public void onApplicationEvent(ContextRefreshedEvent event) {
        if (autoStart) {
            periodicReconciliation.start();
        }
    }

    @Override
    public void destroy() {
        periodicReconciliation.destroy();
    }

    public void reconcile() {
        adapter.reconcile(schedules.findEnabled());
    }
}
