package io.saasforge.scheduledtask.adapter.scheduler.xxl;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.security.ExecutionScope;
import io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerResult;
import io.saasforge.scheduledtask.core.service.TriggerScheduledTaskCommand;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class XxlJobScheduledTaskHandlerTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-07-22T08:00:00.987Z"), ZoneOffset.UTC);

    @Test
    void triggersEnabledXxlJobScheduleFromJsonParam() {
        ScheduledTaskScheduleRepository schedules = mock(ScheduledTaskScheduleRepository.class);
        ScheduledTaskTriggerOrchestrator orchestrator = mock(ScheduledTaskTriggerOrchestrator.class);
        when(schedules.findById(101L)).thenReturn(Optional.of(schedule(
                ScheduledTaskSchedulerType.XXL_JOB,
                ScheduledTaskScheduleStatus.ENABLED,
                ScheduledTaskClusterPolicy.SINGLETON
        )));
        when(orchestrator.trigger(any(TriggerScheduledTaskCommand.class)))
                .thenReturn(ScheduledTaskTriggerResult.direct(501L));

        XxlJobScheduledTaskHandler handler = handler(schedules, orchestrator);

        XxlJobScheduledTaskHandler.Result result = handler.handle("{\"scheduleId\":\"101\"}");

        assertThat(result.success()).isTrue();
        ArgumentCaptor<TriggerScheduledTaskCommand> command = ArgumentCaptor.forClass(TriggerScheduledTaskCommand.class);
        verify(orchestrator).trigger(command.capture());
        assertThat(command.getValue().tenantId()).isEqualTo(2L);
        assertThat(command.getValue().sourceAppId()).isEqualTo(1L);
        assertThat(command.getValue().schedulerType()).isEqualTo(ScheduledTaskSchedulerType.XXL_JOB);
        assertThat(command.getValue().scheduledFireAt()).isEqualTo(Instant.parse("2026-07-22T08:00:00Z"));
        assertThat(command.getValue().nodeId()).isEqualTo("node-a");
        assertThat(command.getValue().fireInstanceKey()).isEqualTo("SINGLETON");
    }

    @Test
    void xxlCallbackCarriesPersistedPlatformScopeWithoutAnAppOverride() {
        ScheduledTaskScheduleRepository schedules = mock(ScheduledTaskScheduleRepository.class);
        ScheduledTaskTriggerOrchestrator orchestrator = mock(ScheduledTaskTriggerOrchestrator.class);
        ScheduledTaskSchedule plan = ScheduledTaskSchedule.create(101L, 1L, null, 201L,
                "platform", "Platform", ScheduledTaskSchedulerType.XXL_JOB, ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.FIXED_DELAY, null, Duration.ofMinutes(5), "UTC", Map.of(),
                ScheduledTaskClusterPolicy.SINGLETON, ScheduledTaskConcurrencyPolicy.ALLOW,
                ScheduledTaskMisfirePolicy.FIRE_ONCE, 1, Duration.ofMinutes(1), CLOCK.instant(), ExecutionScope.PLATFORM);
        plan.enable(null, CLOCK.instant());
        when(schedules.findById(101L)).thenReturn(Optional.of(plan));
        assertThat(handler(schedules, orchestrator).handle("101").success()).isTrue();
        ArgumentCaptor<TriggerScheduledTaskCommand> command = ArgumentCaptor.forClass(TriggerScheduledTaskCommand.class);
        verify(orchestrator).trigger(command.capture());
        assertThat(command.getValue().executionScope()).isEqualTo(ExecutionScope.PLATFORM);
        assertThat(command.getValue().sourceAppId()).isNull();
        assertThat(command.getValue().requester().actorId()).isNull();
    }

    @Test
    void rejectsDisabledScheduleWithoutTriggering() {
        ScheduledTaskScheduleRepository schedules = mock(ScheduledTaskScheduleRepository.class);
        ScheduledTaskTriggerOrchestrator orchestrator = mock(ScheduledTaskTriggerOrchestrator.class);
        when(schedules.findById(101L)).thenReturn(Optional.of(schedule(
                ScheduledTaskSchedulerType.XXL_JOB,
                ScheduledTaskScheduleStatus.DISABLED,
                ScheduledTaskClusterPolicy.SINGLETON
        )));

        XxlJobScheduledTaskHandler.Result result = handler(schedules, orchestrator).handle("101");

        assertThat(result.success()).isFalse();
        assertThat(result.message()).contains("disabled");
        verifyNoInteractions(orchestrator);
    }

    @Test
    void rejectsNonXxlJobScheduleWithoutTriggering() {
        ScheduledTaskScheduleRepository schedules = mock(ScheduledTaskScheduleRepository.class);
        ScheduledTaskTriggerOrchestrator orchestrator = mock(ScheduledTaskTriggerOrchestrator.class);
        when(schedules.findById(101L)).thenReturn(Optional.of(schedule(
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskScheduleStatus.ENABLED,
                ScheduledTaskClusterPolicy.SINGLETON
        )));

        XxlJobScheduledTaskHandler.Result result = handler(schedules, orchestrator).handle("101");

        assertThat(result.success()).isFalse();
        assertThat(result.message()).contains("XXL_JOB");
        verifyNoInteractions(orchestrator);
    }

    @Test
    void rejectsMissingScheduleWithoutTriggering() {
        ScheduledTaskScheduleRepository schedules = mock(ScheduledTaskScheduleRepository.class);
        ScheduledTaskTriggerOrchestrator orchestrator = mock(ScheduledTaskTriggerOrchestrator.class);
        when(schedules.findById(101L)).thenReturn(Optional.empty());

        XxlJobScheduledTaskHandler.Result result = handler(schedules, orchestrator).handle("101");

        assertThat(result.success()).isFalse();
        assertThat(result.message()).contains("not found");
        verifyNoInteractions(orchestrator);
    }

    @Test
    void rejectsMalformedCallbackPayloadWithoutTriggering() {
        ScheduledTaskScheduleRepository schedules = mock(ScheduledTaskScheduleRepository.class);
        ScheduledTaskTriggerOrchestrator orchestrator = mock(ScheduledTaskTriggerOrchestrator.class);

        XxlJobScheduledTaskHandler.Result result = handler(schedules, orchestrator)
                .handle("{\"scheduleId\":101}");

        assertThat(result.success()).isFalse();
        assertThat(result.message()).contains("scheduleId is required");
        verifyNoInteractions(orchestrator);
    }

    @Test
    void rejectsCallbackPayloadWithExtraFieldsWithoutTriggering() {
        ScheduledTaskScheduleRepository schedules = mock(ScheduledTaskScheduleRepository.class);
        ScheduledTaskTriggerOrchestrator orchestrator = mock(ScheduledTaskTriggerOrchestrator.class);

        XxlJobScheduledTaskHandler.Result result = handler(schedules, orchestrator)
                .handle("{\"scheduleId\":\"101\",\"tenantId\":\"2\"}");

        assertThat(result.success()).isFalse();
        assertThat(result.message()).contains("scheduleId is required");
        verifyNoInteractions(orchestrator);
    }

    @Test
    void usesNodeIdAsBroadcastFireInstanceKey() {
        ScheduledTaskScheduleRepository schedules = mock(ScheduledTaskScheduleRepository.class);
        ScheduledTaskTriggerOrchestrator orchestrator = mock(ScheduledTaskTriggerOrchestrator.class);
        when(schedules.findById(101L)).thenReturn(Optional.of(schedule(
                ScheduledTaskSchedulerType.XXL_JOB,
                ScheduledTaskScheduleStatus.ENABLED,
                ScheduledTaskClusterPolicy.BROADCAST
        )));
        when(orchestrator.trigger(any(TriggerScheduledTaskCommand.class)))
                .thenReturn(ScheduledTaskTriggerResult.direct(501L));

        XxlJobScheduledTaskHandler.Result result = handler(schedules, orchestrator).handle("101");

        assertThat(result.success()).isTrue();
        ArgumentCaptor<TriggerScheduledTaskCommand> command = ArgumentCaptor.forClass(TriggerScheduledTaskCommand.class);
        verify(orchestrator).trigger(command.capture());
        assertThat(command.getValue().fireInstanceKey()).isEqualTo("node-a");
    }

    private static XxlJobScheduledTaskHandler handler(
            ScheduledTaskScheduleRepository schedules,
            ScheduledTaskTriggerOrchestrator orchestrator
    ) {
        return new XxlJobScheduledTaskHandler(
                schedules,
                orchestrator,
                ScheduledTaskNodeIdentity.of("node-a"),
                CLOCK,
                new tools.jackson.databind.json.JsonMapper()
        );
    }

    private static ScheduledTaskSchedule schedule(
            ScheduledTaskSchedulerType schedulerType,
            ScheduledTaskScheduleStatus status,
            ScheduledTaskClusterPolicy clusterPolicy
    ) {
        Instant now = CLOCK.instant();
        return ScheduledTaskSchedule.rehydrate(
                101L,
                2L,
                1L,
                201L,
                "daily-cleanup",
                "Daily cleanup",
                schedulerType,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.CRON,
                "0 0 * * * ?",
                null,
                "UTC",
                Map.of(),
                clusterPolicy,
                ScheduledTaskConcurrencyPolicy.ALLOW,
                ScheduledTaskMisfirePolicy.SKIP,
                3,
                Duration.ofMinutes(1),
                status,
                null,
                null,
                now,
                now,
                0
        , null, io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus.NOT_SYNCED, null, null, io.saasforge.security.ExecutionScope.APP);
    }
}
