package io.saasforge.reporting.application.schedule;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.application.port.ReportPrincipalContextPort;
import io.saasforge.reporting.application.port.ReportScheduleRepository;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.schedule.ReportSchedule;
import io.saasforge.reporting.domain.schedule.ReportScheduleStatus;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportScheduledExecutionServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-23T01:00:00Z");

    @Test
    void scheduledTriggerRebuildsPrincipalContextBeforeSubmittingExecution() {
        ReportScheduleRepository schedules = mock(ReportScheduleRepository.class);
        ReportPrincipalContextPort principals = mock(ReportPrincipalContextPort.class);
        ReportExecutionApplicationService executions = mock(ReportExecutionApplicationService.class);
        ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
        ReportSchedule schedule = schedule(canonicalJson, null);
        SecurityContext reloaded = context();
        ReportExecution queued = execution();
        when(schedules.findById(9L, 1L, 901L)).thenReturn(Optional.of(schedule));
        when(principals.reloadAndAuthorize(1L, "platform", 9L, 1001L)).thenReturn(reloaded);
        when(executions.submitScheduled(any(), any(), any())).thenReturn(queued);
        when(schedules.update(any())).thenReturn(true);
        ReportScheduledExecutionService service = new ReportScheduledExecutionService(
                schedules, principals, executions, new ReportAccessPolicy(), canonicalJson);

        ReportExecution result = service.execute(new ReportScheduledExecutionService.ScheduledTrigger(
                901L, 101L, "monthly-sales", 9L, 1L, "platform", 6001L, NOW, NOW.plusSeconds(3600), false));

        assertThat(result).isSameAs(queued);
        verify(principals).reloadAndAuthorize(1L, "platform", 9L, 1001L);
        ArgumentCaptor<ReportExecutionApplicationService.SubmitReportCommand> submitted =
                ArgumentCaptor.forClass(ReportExecutionApplicationService.SubmitReportCommand.class);
        ArgumentCaptor<SecurityContext> executionContext = ArgumentCaptor.forClass(SecurityContext.class);
        verify(executions).submitScheduled(executionContext.capture(), eq(schedule), submitted.capture());
        assertThat(executionContext.getValue().actor().actorId()).isEqualTo(1001L);
        assertThat(executionContext.getValue().sessionId()).isNull();
        assertThat(submitted.getValue().reportVersionId()).isNull();
        assertThat(submitted.getValue().triggerType()).isEqualTo(ReportTriggerType.SCHEDULED);
        assertThat(submitted.getValue().idempotencyKey()).isEqualTo("schedule:901:6001");
        assertThat(submitted.getValue().parameters()).containsEntry("region", ReportScalar.text("HK"));

        ArgumentCaptor<ReportSchedule> updated = ArgumentCaptor.forClass(ReportSchedule.class);
        verify(schedules).update(updated.capture());
        assertThat(updated.getValue().lastExecutionId()).isEqualTo(701L);
        assertThat(updated.getValue().lastTriggerAt()).isEqualTo(NOW);
        assertThat(updated.getValue().nextTriggerAt()).isEqualTo(NOW.plusSeconds(3600));
    }

    @Test
    void scheduledTriggerRejectsPrincipalWithoutExecutionRunPermission() {
        ReportScheduleRepository schedules = mock(ReportScheduleRepository.class);
        ReportPrincipalContextPort principals = mock(ReportPrincipalContextPort.class);
        ReportExecutionApplicationService executions = mock(ReportExecutionApplicationService.class);
        ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
        when(schedules.findById(9L, 1L, 901L)).thenReturn(Optional.of(schedule(canonicalJson, null)));
        when(principals.reloadAndAuthorize(1L, "platform", 9L, 1001L)).thenReturn(context(Set.of()));
        ReportScheduledExecutionService service = new ReportScheduledExecutionService(
                schedules, principals, executions, new ReportAccessPolicy(), canonicalJson);

        assertThatThrownBy(() -> service.execute(new ReportScheduledExecutionService.ScheduledTrigger(
                901L, 101L, "monthly-sales", 9L, 1L, "platform", 6001L, NOW, NOW.plusSeconds(3600), false)))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_FORBIDDEN");

        org.mockito.Mockito.verifyNoInteractions(executions);
    }

    @Test
    void manualTriggerCanRunDisabledSchedule() {
        ReportScheduleRepository schedules = mock(ReportScheduleRepository.class);
        ReportPrincipalContextPort principals = mock(ReportPrincipalContextPort.class);
        ReportExecutionApplicationService executions = mock(ReportExecutionApplicationService.class);
        ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
        ReportSchedule disabled = schedule(canonicalJson, null, ReportScheduleStatus.DISABLED);
        when(schedules.findById(9L, 1L, 901L)).thenReturn(Optional.of(disabled));
        when(principals.reloadAndAuthorize(1L, "platform", 9L, 1001L)).thenReturn(context());
        when(executions.submitScheduled(any(), any(), any())).thenReturn(execution());
        when(schedules.update(any())).thenReturn(true);
        ReportScheduledExecutionService service = new ReportScheduledExecutionService(
                schedules, principals, executions, new ReportAccessPolicy(), canonicalJson);

        ReportExecution result = service.execute(new ReportScheduledExecutionService.ScheduledTrigger(
                901L, 101L, "monthly-sales", 9L, 1L, "platform", 6001L, NOW, null, true));

        assertThat(result.id()).isEqualTo(701L);
        verify(executions).submitScheduled(any(), any(), any());
    }

    @Test
    void scheduledTriggerSubmitsStoredFixedVersionWhenConfigured() {
        ReportScheduleRepository schedules = mock(ReportScheduleRepository.class);
        ReportPrincipalContextPort principals = mock(ReportPrincipalContextPort.class);
        ReportExecutionApplicationService executions = mock(ReportExecutionApplicationService.class);
        ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
        ReportSchedule fixed = schedule(canonicalJson, 202L);
        when(schedules.findById(9L, 1L, 901L)).thenReturn(Optional.of(fixed));
        when(principals.reloadAndAuthorize(1L, "platform", 9L, 1001L)).thenReturn(context());
        when(executions.submitScheduled(any(), eq(fixed), any())).thenReturn(execution());
        when(schedules.update(any())).thenReturn(true);
        ReportScheduledExecutionService service = new ReportScheduledExecutionService(
                schedules, principals, executions, new ReportAccessPolicy(), canonicalJson);

        service.execute(new ReportScheduledExecutionService.ScheduledTrigger(
                901L, 101L, "monthly-sales", 9L, 1L, "platform", 6001L, NOW, NOW.plusSeconds(3600), false));

        ArgumentCaptor<ReportExecutionApplicationService.SubmitReportCommand> submitted =
                ArgumentCaptor.forClass(ReportExecutionApplicationService.SubmitReportCommand.class);
        verify(executions).submitScheduled(any(), eq(fixed), submitted.capture());
        assertThat(submitted.getValue().reportVersionId()).isNull();
        assertThat(fixed.reportVersionId()).isEqualTo(202L);
        assertThat(submitted.getValue().triggerType()).isEqualTo(ReportTriggerType.SCHEDULED);
    }

    @Test
    void fixedScheduleUsesItsStoredRouteBindingForEveryTrigger() {
        ReportScheduleRepository schedules = mock(ReportScheduleRepository.class);
        ReportPrincipalContextPort principals = mock(ReportPrincipalContextPort.class);
        ReportExecutionApplicationService executions = mock(ReportExecutionApplicationService.class);
        ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
        ReportSchedule fixed = new ReportSchedule(
                901L, 9L, 1L, 101L, "monthly-sales", 202L,
                ReportSchedule.SelectionMode.FIXED, 303L, 801L,
                "Daily sales", "Asia/Shanghai", "0 0 9 * * *",
                canonicalJson.tree(new ReportScheduleParameters(
                        Map.of("region", ReportScalar.text("HK")))).get("parameters"), 1001L,
                JsonNodeFactory.instance.objectNode(), JsonNodeFactory.instance.objectNode(),
                ReportScheduleStatus.ENABLED, null, null, null, null,
                1001L, 1001L, NOW, NOW, 0L);
        when(schedules.findById(9L, 1L, 901L)).thenReturn(Optional.of(fixed));
        when(principals.reloadAndAuthorize(1L, "platform", 9L, 1001L)).thenReturn(context());
        when(executions.submitScheduled(any(), eq(fixed), any())).thenReturn(execution());
        when(schedules.update(any())).thenReturn(true);
        ReportScheduledExecutionService service = new ReportScheduledExecutionService(
                schedules, principals, executions, new ReportAccessPolicy(), canonicalJson);

        service.execute(new ReportScheduledExecutionService.ScheduledTrigger(
                901L, 101L, "monthly-sales", 9L, 1L, "platform", 6001L,
                NOW, NOW.plusSeconds(3600), false));

        ArgumentCaptor<ReportExecutionApplicationService.SubmitReportCommand> submitted =
                ArgumentCaptor.forClass(ReportExecutionApplicationService.SubmitReportCommand.class);
        verify(executions).submitScheduled(any(), eq(fixed), submitted.capture());
        assertThat(submitted.getValue().reportVersionId()).isNull();
        assertThat(submitted.getValue().idempotencyKey()).isEqualTo("schedule:901:6001");
    }

    @Test
    void followScheduleSelectsThroughTheCurrentExecutionAuthorityAtTriggerTime() {
        ReportScheduleRepository schedules = mock(ReportScheduleRepository.class);
        ReportPrincipalContextPort principals = mock(ReportPrincipalContextPort.class);
        ReportExecutionApplicationService executions = mock(ReportExecutionApplicationService.class);
        ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
        ReportSchedule following = new ReportSchedule(
                901L, 9L, 1L, 101L, "monthly-sales", null,
                ReportSchedule.SelectionMode.FOLLOW, null, 801L,
                "Daily sales", "Asia/Shanghai", "0 0 9 * * *",
                canonicalJson.tree(new ReportScheduleParameters(
                        Map.of("region", ReportScalar.text("HK")))).get("parameters"), 1001L,
                JsonNodeFactory.instance.objectNode(), JsonNodeFactory.instance.objectNode(),
                ReportScheduleStatus.ENABLED, null, null, null, null,
                1001L, 1001L, NOW, NOW, 0L);
        when(schedules.findById(9L, 1L, 901L)).thenReturn(Optional.of(following));
        when(principals.reloadAndAuthorize(1L, "platform", 9L, 1001L)).thenReturn(context());
        when(executions.submitScheduled(any(), any(), any())).thenReturn(execution());
        when(schedules.update(any())).thenReturn(true);
        ReportScheduledExecutionService service = new ReportScheduledExecutionService(
                schedules, principals, executions, new ReportAccessPolicy(), canonicalJson);

        service.execute(new ReportScheduledExecutionService.ScheduledTrigger(
                901L, 101L, "monthly-sales", 9L, 1L, "platform", 6001L,
                NOW, NOW.plusSeconds(3600), false));

        verify(executions).submitScheduled(any(), any(), any());
    }

    private static ReportSchedule schedule(ReportCanonicalJson canonicalJson, Long reportVersionId) {
        return schedule(canonicalJson, reportVersionId, ReportScheduleStatus.ENABLED);
    }

    private static ReportSchedule schedule(
            ReportCanonicalJson canonicalJson,
            Long reportVersionId,
            ReportScheduleStatus status
    ) {
        return new ReportSchedule(
                901L, 9L, 1L, 101L, "monthly-sales", reportVersionId, reportVersionId == null ? ReportSchedule.SelectionMode.FOLLOW : ReportSchedule.SelectionMode.FIXED,
                reportVersionId == null ? null : 303L, 801L,
                "Daily sales", "Asia/Shanghai", "0 0 9 * * *",
                canonicalJson.tree(new ReportScheduleParameters(
                        Map.of("region", ReportScalar.text("HK")))).get("parameters"), 1001L,
                JsonNodeFactory.instance.objectNode(), JsonNodeFactory.instance.objectNode(),
                status, null, null, null, null,
                1001L, 1001L, NOW, NOW, 0L);
    }

    private static SecurityContext context() {
        return context(Set.of("report:execution:run"));
    }

    private static SecurityContext context(Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(9L, "tenant-9", "PLATFORM", "Tenant 9", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Scheduler owner", "INTERNAL"),
                Set.of(), permissions, List.of(), "trace-scheduled");
    }

    private static ReportExecution execution() {
        return ReportExecution.queue(
                701L, 1L, 9L, 101L, 201L, 1001L, 1001L, 7001L,
                "schedule:901:6001", ReportTriggerType.SCHEDULED,
                new ReportParameterEnvelope(Map.of()),
                "parameter-digest", "scope-digest", "security-digest", "plan-digest", NOW, 900L);
    }
}
