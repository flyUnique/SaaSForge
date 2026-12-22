package io.saasforge.reporting.adapter.scheduledtask;

import io.saasforge.reporting.application.schedule.ReportScheduledExecutionService;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDirectResult;
import io.saasforge.scheduledtask.core.service.ScheduledTaskExecutionContext;
import io.saasforge.scheduledtask.core.service.ScheduledTaskRequester;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportScheduledTaskHandlerTest {

    private static final Instant NOW = Instant.parse("2026-08-23T01:00:00Z");

    @Test
    void doesNotRequestAParameterlessDefaultScheduleDuringApplicationBootstrap() {
        ReportScheduledTaskHandler handler = new ReportScheduledTaskHandler(
                mock(ReportScheduledExecutionService.class)
        );

        assertThat(handler.autoCreateDefaultSchedule()).isFalse();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("invalidIds")
    void rejectsNoncanonicalScheduleAndDefinitionIdsBeforeExecution(Object value) {
        for (String field : java.util.List.of("reportScheduleId", "reportDefinitionId")) {
            ReportScheduledExecutionService service = mock(ReportScheduledExecutionService.class);
            when(service.execute(org.mockito.ArgumentMatchers.any())).thenReturn(execution());
            var payload = new java.util.LinkedHashMap<String, Object>(Map.of(
                    "reportScheduleId", "901", "reportDefinitionId", "101",
                    "reportCode", "monthly-sales", "sourceAppCode", "platform"));
            payload.put(field, value);
            var handler = new ReportScheduledTaskHandler(service);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> handler.executeDirect(new ScheduledTaskExecutionContext(
                    taskSchedule(), 6001L, NOW, payload, ScheduledTaskRequester.system())))
                    .isInstanceOf(IllegalArgumentException.class);
            org.mockito.Mockito.verifyNoInteractions(service);
        }
    }

    private static java.util.stream.Stream<Object> invalidIds() {
        return java.util.stream.Stream.of(1, 1L, 1.9d, new java.math.BigDecimal("1.9"),
                new java.math.BigInteger("18446744073709551617"), "01", "+1", " 1", "1 ", "0", "-1",
                "9223372036854775808", true, "");
    }

    @Test
    void directHandlerUsesReportingPayloadAndReturnsExecutionId() {
        ReportScheduledExecutionService service = mock(ReportScheduledExecutionService.class);
        when(service.execute(org.mockito.ArgumentMatchers.any())).thenReturn(execution());
        ReportScheduledTaskHandler handler = new ReportScheduledTaskHandler(service);

        ScheduledTaskDirectResult result = handler.executeDirect(new ScheduledTaskExecutionContext(
                taskSchedule(), 6001L, NOW,
                Map.of(
                        "reportScheduleId", "901",
                        "reportDefinitionId", "101",
                        "reportCode", "monthly-sales",
                        "sourceAppCode", "platform"),
                ScheduledTaskRequester.system()));

        assertThat(handler.handlerKey()).isEqualTo("REPORT_SCHEDULED_EXECUTION");
        assertThat(handler.autoCreateDefaultSchedule()).isFalse();
        assertThat(handler.supportedExecutionModes()).containsExactly(ScheduledTaskExecutionMode.DIRECT);
        assertThat(result.summary()).containsEntry("executionId", "701");
        ArgumentCaptor<ReportScheduledExecutionService.ScheduledTrigger> trigger =
                ArgumentCaptor.forClass(ReportScheduledExecutionService.ScheduledTrigger.class);
        verify(service).execute(trigger.capture());
        assertThat(trigger.getValue().reportScheduleId()).isEqualTo(901L);
        assertThat(trigger.getValue().reportDefinitionId()).isEqualTo(101L);
        assertThat(trigger.getValue().reportCode()).isEqualTo("monthly-sales");
        assertThat(trigger.getValue().tenantId()).isEqualTo(9L);
        assertThat(trigger.getValue().sourceAppId()).isEqualTo(1L);
        assertThat(trigger.getValue().triggerRecordId()).isEqualTo(6001L);
        assertThat(trigger.getValue().manual()).isFalse();
    }

    private static ScheduledTaskSchedule taskSchedule() {
        ScheduledTaskSchedule schedule = ScheduledTaskSchedule.create(
                801L, 9L, 1L, 501L, "report-schedule-901", "Daily sales",
                ScheduledTaskSchedulerType.SPRING, ScheduledTaskExecutionMode.DIRECT,
                ScheduledTaskScheduleType.CRON, "0 0 9 * * *", null, "Asia/Shanghai",
                Map.of("reportScheduleId", "901"), ScheduledTaskClusterPolicy.SINGLETON,
                ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING, ScheduledTaskMisfirePolicy.FIRE_ONCE,
                1, Duration.ofMinutes(10), NOW, io.saasforge.security.ExecutionScope.APP);
        schedule.enable(NOW.plusSeconds(3600), NOW);
        return schedule;
    }

    private static ReportExecution execution() {
        return ReportExecution.queue(
                701L, 1L, 9L, 101L, 201L, 1001L, 1001L, 7001L,
                "schedule:901:6001", ReportTriggerType.SCHEDULED,
                new ReportParameterEnvelope(Map.of()),
                "parameter-digest", "scope-digest", "security-digest", "plan-digest", NOW, 900L);
    }
}
