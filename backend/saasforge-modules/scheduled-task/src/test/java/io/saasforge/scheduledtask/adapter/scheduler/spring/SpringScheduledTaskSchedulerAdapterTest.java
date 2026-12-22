package io.saasforge.scheduledtask.adapter.scheduler.spring;

import io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity;
import io.saasforge.security.ExecutionScope;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.service.ScheduledTaskConflictException;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.core.service.TriggerScheduledTaskCommand;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SpringScheduledTaskSchedulerAdapterTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-07-22T03:00:00Z"), ZoneOffset.UTC);

    @Test
    void reconcileRefreshesChangedSpringSchedulesAndUnregistersStaleOnes() {
        TaskScheduler taskScheduler = mock(TaskScheduler.class);
        ScheduledTaskTriggerOrchestrator orchestrator = mock(ScheduledTaskTriggerOrchestrator.class);
        ScheduledTaskScheduleRepository schedules = mock(ScheduledTaskScheduleRepository.class);
        ScheduledFuture<?> firstFuture = mock(ScheduledFuture.class);
        ScheduledFuture<?> secondFuture = mock(ScheduledFuture.class);
        doReturn(firstFuture)
                .when(taskScheduler)
                .scheduleWithFixedDelay(any(Runnable.class), eq(Duration.ofMinutes(5)));
        doReturn(secondFuture)
                .when(taskScheduler)
                .scheduleWithFixedDelay(any(Runnable.class), eq(Duration.ofMinutes(10)));
        when(schedules.updateIfVersionMatches(any(ScheduledTaskSchedule.class), anyLong())).thenReturn(true);
        SpringScheduledTaskSchedulerAdapter adapter = new SpringScheduledTaskSchedulerAdapter(
                taskScheduler,
                orchestrator,
                schedules,
                ScheduledTaskNodeIdentity.of("admin-node-1"),
                CLOCK
        );

        ScheduledTaskSchedule schedule = fixedDelaySchedule(Duration.ofMinutes(5));
        adapter.reconcile(List.of(schedule));
        adapter.reconcile(List.of(schedule));

        verify(taskScheduler, times(1)).scheduleWithFixedDelay(any(Runnable.class), eq(Duration.ofMinutes(5)));

        adapter.reconcile(List.of(fixedDelaySchedule(Duration.ofMinutes(10))));

        verify(firstFuture).cancel(false);
        verify(taskScheduler, times(1)).scheduleWithFixedDelay(any(Runnable.class), eq(Duration.ofMinutes(10)));

        adapter.reconcile(List.of());

        verify(secondFuture).cancel(false);
    }

    @Test
    void springCallbackTreatsScheduledTaskConflictsAsSkippedTriggers() {
        TaskScheduler taskScheduler = mock(TaskScheduler.class);
        ScheduledTaskTriggerOrchestrator orchestrator = mock(ScheduledTaskTriggerOrchestrator.class);
        ScheduledTaskScheduleRepository schedules = mock(ScheduledTaskScheduleRepository.class);
        ScheduledFuture<?> future = mock(ScheduledFuture.class);
        ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
        doReturn(future)
                .when(taskScheduler)
                .scheduleWithFixedDelay(callback.capture(), eq(Duration.ofMinutes(5)));
        when(schedules.updateIfVersionMatches(any(ScheduledTaskSchedule.class), anyLong())).thenReturn(true);
        ScheduledTaskSchedule schedule = fixedDelaySchedule(Duration.ofMinutes(5));
        when(schedules.findById(schedule.tenantId(), schedule.id())).thenReturn(Optional.of(schedule));
        doThrow(new ScheduledTaskConflictException("SCHEDULED_TASK_TRIGGER_CONFLICT"))
                .when(orchestrator)
                .trigger(any(TriggerScheduledTaskCommand.class));
        SpringScheduledTaskSchedulerAdapter adapter = new SpringScheduledTaskSchedulerAdapter(
                taskScheduler,
                orchestrator,
                schedules,
                ScheduledTaskNodeIdentity.of("admin-node-1"),
                CLOCK
        );

        adapter.register(schedule);

        assertThatCode(() -> callback.getValue().run()).doesNotThrowAnyException();
    }

    @Test
    void springCallbackCarriesPlatformScopeFromReloadedPlan() {
        TaskScheduler scheduler = mock(TaskScheduler.class);
        ScheduledTaskTriggerOrchestrator orchestrator = mock(ScheduledTaskTriggerOrchestrator.class);
        ScheduledTaskScheduleRepository schedules = mock(ScheduledTaskScheduleRepository.class);
        ArgumentCaptor<Runnable> callback = ArgumentCaptor.forClass(Runnable.class);
        doReturn(mock(ScheduledFuture.class)).when(scheduler)
                .scheduleWithFixedDelay(callback.capture(), eq(Duration.ofMinutes(5)));
        ScheduledTaskSchedule plan = ScheduledTaskSchedule.create(101L, 1L, null, 201L,
                "platform", "Platform", ScheduledTaskSchedulerType.SPRING, ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.FIXED_DELAY, null, Duration.ofMinutes(5), "UTC", Map.of(),
                ScheduledTaskClusterPolicy.SINGLETON, ScheduledTaskConcurrencyPolicy.ALLOW,
                ScheduledTaskMisfirePolicy.FIRE_ONCE, 1, Duration.ofMinutes(1), CLOCK.instant(), ExecutionScope.PLATFORM);
        plan.enable(null, CLOCK.instant());
        when(schedules.findById(1L, 101L)).thenReturn(Optional.of(plan));
        SpringScheduledTaskSchedulerAdapter adapter = new SpringScheduledTaskSchedulerAdapter(scheduler, orchestrator,
                schedules, ScheduledTaskNodeIdentity.of("node-1"), CLOCK);
        adapter.register(plan);
        callback.getValue().run();
        ArgumentCaptor<TriggerScheduledTaskCommand> command = ArgumentCaptor.forClass(TriggerScheduledTaskCommand.class);
        verify(orchestrator).trigger(command.capture());
        assertThat(command.getValue().executionScope()).isEqualTo(ExecutionScope.PLATFORM);
        assertThat(command.getValue().sourceAppId()).isNull();
        assertThat(command.getValue().requester().actorId()).isNull();
    }

    private static ScheduledTaskSchedule fixedDelaySchedule(Duration fixedDelay) {
        return ScheduledTaskSchedule.rehydrate(
                101L,
                2L,
                1L,
                201L,
                "cleanup",
                "Cleanup",
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_DELAY,
                null,
                fixedDelay,
                "UTC",
                Map.of(),
                ScheduledTaskClusterPolicy.SINGLETON,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                ScheduledTaskMisfirePolicy.FIRE_ONCE,
                3,
                Duration.ofMinutes(5),
                ScheduledTaskScheduleStatus.ENABLED,
                null,
                null,
                CLOCK.instant().minus(Duration.ofHours(1)),
                CLOCK.instant().minus(Duration.ofMinutes(1)),
                0
        , null, io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus.NOT_SYNCED, null, null, io.saasforge.security.ExecutionScope.APP);
    }
}
