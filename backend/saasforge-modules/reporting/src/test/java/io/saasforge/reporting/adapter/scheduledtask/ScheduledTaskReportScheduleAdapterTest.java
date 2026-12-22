package io.saasforge.reporting.adapter.scheduledtask;

import io.saasforge.reporting.application.port.ReportSchedulePort;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.service.CreateScheduledTaskScheduleCommand;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.core.service.UpdateScheduledTaskScheduleCommand;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScheduledTaskReportScheduleAdapterTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-24T01:00:00Z"), ZoneOffset.UTC);

    @Test
    void returnsTheCanonicalExecutionIdWrittenByTheCurrentDirectHandler() {
        assertThat(triggerAdapter(Map.of("executionId", "701")).trigger(context(), 801L)).isEqualTo(701L);
    }

    @ParameterizedTest
    @MethodSource("invalidExecutionIds")
    void refusesToCoerceAnInvalidPersistedDirectResult(Object id) {
        var adapter = triggerAdapter(id == null ? Map.of() : Map.of("executionId", id));
        assertThatThrownBy(() -> adapter.trigger(context(), 801L)).isInstanceOf(RuntimeException.class);
    }

    private static Stream<Object> invalidExecutionIds() {
        return Stream.of(null, 701, 701L, 701.5, new java.math.BigInteger("18446744073709552317"),
                "0701", "+701", " 701 ", "0", "-1", "9223372036854775808", true, "");
    }

    private static ScheduledTaskReportScheduleAdapter triggerAdapter(Map<String, Object> summary) {
        var schedules = mock(ScheduledTaskScheduleService.class);
        var triggers = mock(ScheduledTaskTriggerOrchestrator.class);
        var records = mock(ScheduledTaskTriggerRecordRepository.class);
        var record = mock(io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord.class);
        when(schedules.get(9L, 801L)).thenReturn(schedule(801L, ScheduledTaskSchedulerType.XXL_JOB));
        when(triggers.trigger(any())).thenReturn(
                io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerResult.direct(901L));
        when(records.findById(9L, 901L)).thenReturn(Optional.of(record));
        when(record.resultSummary()).thenReturn(summary);
        return new ScheduledTaskReportScheduleAdapter(mock(ScheduledTaskDefinitionService.class), schedules,
                triggers, records, List.of(), CLOCK,
                new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"));
    }

    @Test
    void createDelegatesSchedulerChoiceToScheduledTaskDefaults() {
        ScheduledTaskDefinitionService definitions = mock(ScheduledTaskDefinitionService.class);
        ScheduledTaskScheduleService schedules = mock(ScheduledTaskScheduleService.class);
        when(definitions.listActive(1L)).thenReturn(List.of(reportTaskDefinition()));
        when(schedules.createSchedule(any())).thenReturn(schedule(801L, ScheduledTaskSchedulerType.XXL_JOB));
        ScheduledTaskReportScheduleAdapter adapter = adapter(definitions, schedules);

        ReportSchedulePort.CreatedReportScheduleTrigger created = adapter.create(
                context(),
                new ReportSchedulePort.CreateReportScheduleTriggerRequest(
                        101L,
                        "platform",
                        "report-schedule-901",
                        "Daily sales",
                        "0 0 9 * * *",
                        "Asia/Shanghai",
                        Map.of("reportScheduleId", "901")));

        assertThat(created.scheduledTaskScheduleId()).isEqualTo(801L);
        ArgumentCaptor<CreateScheduledTaskScheduleCommand> command =
                ArgumentCaptor.forClass(CreateScheduledTaskScheduleCommand.class);
        verify(schedules).createSchedule(command.capture());
        assertThat(command.getValue().schedulerType()).isNull();
    }

    @Test
    void updateDelegatesSchedulerChoiceToScheduledTaskDefaults() {
        ScheduledTaskScheduleService schedules = mock(ScheduledTaskScheduleService.class);
        when(schedules.get(9L, 801L)).thenReturn(schedule(801L, ScheduledTaskSchedulerType.XXL_JOB));
        when(schedules.updateSchedule(any())).thenReturn(schedule(801L, ScheduledTaskSchedulerType.XXL_JOB));
        ScheduledTaskReportScheduleAdapter adapter = adapter(mock(ScheduledTaskDefinitionService.class), schedules);

        adapter.update(
                context(),
                new ReportSchedulePort.UpdateReportScheduleTriggerRequest(
                        801L,
                        "Daily sales",
                        "0 0 9 * * *",
                        "Asia/Shanghai",
                        Map.of("reportScheduleId", "901")));

        ArgumentCaptor<UpdateScheduledTaskScheduleCommand> command =
                ArgumentCaptor.forClass(UpdateScheduledTaskScheduleCommand.class);
        verify(schedules).updateSchedule(command.capture());
        assertThat(command.getValue().schedulerType()).isNull();
    }

    private static ScheduledTaskReportScheduleAdapter adapter(
            ScheduledTaskDefinitionService definitions,
            ScheduledTaskScheduleService schedules
    ) {
        return new ScheduledTaskReportScheduleAdapter(definitions, schedules, mock(ScheduledTaskTriggerOrchestrator.class), mock(ScheduledTaskTriggerRecordRepository.class), List.of(), CLOCK, new io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity("report-test-node"));
    }

    private static ScheduledTaskDefinition reportTaskDefinition() {
        return ScheduledTaskDefinition.create(501L, 1L,
                new ReportScheduledTaskHandler(mock(io.saasforge.reporting.application.schedule.ReportScheduledExecutionService.class))
                        .definition(),
                CLOCK.instant());
    }

    private static ScheduledTaskSchedule schedule(Long id, ScheduledTaskSchedulerType schedulerType) {
        return ScheduledTaskSchedule.create(
                id,
                9L,
                1L,
                501L,
                "report-schedule-901",
                "Daily sales",
                schedulerType,
                ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.CRON,
                "0 0 9 * * *",
                null,
                "Asia/Shanghai",
                Map.of("reportScheduleId", "901"),
                ScheduledTaskClusterPolicy.SINGLETON,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING,
                ScheduledTaskMisfirePolicy.FIRE_ONCE,
                1,
                Duration.ofMinutes(30),
                CLOCK.instant(), io.saasforge.security.ExecutionScope.APP);
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(9L, "tenant-9", "ADMIN", "Tenant 9", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.<SecurityDataScope>of(),
                "trace-1");
    }
}
