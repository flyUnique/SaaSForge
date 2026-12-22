package io.saasforge.reporting.application.schedule;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.testsupport.ReportRouteTestFixture;
import io.saasforge.metadatarelease.core.routing.RouteModels;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.application.port.ReportSchedulePort;
import io.saasforge.reporting.application.port.ReportScheduleRepository;
import io.saasforge.reporting.application.port.ReportingNotificationEvent;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportParameterEnvelope;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.schedule.ReportSchedule;
import io.saasforge.reporting.domain.schedule.ReportScheduleStatus;
import io.saasforge.event.model.EventContext;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportScheduleApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-23T01:00:00Z");

    private final ReportDefinitionRepository definitions = mock(ReportDefinitionRepository.class);
    private final ReportScheduleRepository schedules = mock(ReportScheduleRepository.class);
    private final ReportExecutionRepository executions = mock(ReportExecutionRepository.class);
    private final ReportSchedulePort schedulePort = mock(ReportSchedulePort.class);
    private final ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
    private final RouteService routes = ReportRouteTestFixture.routes(201L);
    private ReportScheduleApplicationService service;

    @BeforeEach
    void setUp() {
        service = new ReportScheduleApplicationService(
                new ReportAccessPolicy(), definitions, schedules, executions, schedulePort,
                canonicalJson, Clock.fixed(NOW, ZoneOffset.UTC), () -> 901L,
                ReportNotificationPort.noop(), () -> routes);
    }

    @Test
    void createScheduleStoresReportingScheduleAndCreatesScheduledTaskSchedule() {
        when(definitions.findById(1L, 101L)).thenReturn(Optional.of(definition()));
        when(schedulePort.create(any(), any())).thenReturn(
                new ReportSchedulePort.CreatedReportScheduleTrigger(801L, null));
        when(schedulePort.enable(any(), eq(801L))).thenReturn(
                new ReportSchedulePort.UpdatedReportScheduleTrigger(NOW.plusSeconds(3600)));

        ReportSchedule result = service.create(context(Set.of("report:schedule:write")), createCommand(null));

        ArgumentCaptor<ReportSchedule> stored = ArgumentCaptor.forClass(ReportSchedule.class);
        verify(schedules).insert(stored.capture());
        assertThat(result).isEqualTo(stored.getValue());
        assertThat(result.reportVersionId()).isEqualTo(201L);
        assertThat(result.selectionMode()).isEqualTo(ReportSchedule.SelectionMode.FIXED);
        assertThat(result.routeBindingId()).isEqualTo(900L);
        assertThat(result.executionPrincipalId()).isEqualTo(1001L);
        assertThat(result.scheduledTaskScheduleId()).isEqualTo(801L);
        assertThat(result.nextTriggerAt()).isEqualTo(NOW.plusSeconds(3600));

        ArgumentCaptor<ReportSchedulePort.CreateReportScheduleTriggerRequest> trigger =
                ArgumentCaptor.forClass(ReportSchedulePort.CreateReportScheduleTriggerRequest.class);
        verify(schedulePort).create(any(), trigger.capture());
        assertThat(trigger.getValue().payload())
                .containsEntry("reportScheduleId", "901")
                .containsEntry("reportDefinitionId", "101")
                .containsEntry("reportCode", "monthly-sales");
        assertThat(trigger.getValue().sourceAppCode()).isEqualTo("app-one");
        verify(schedulePort).enable(any(), eq(801L));
    }

    @Test
    void fixedSchedulePinsServerSelectedPreparedVersionAndGenericBinding() {
        RouteService routeAuthority = mock(RouteService.class);
        ReportScheduleApplicationService routedService = new ReportScheduleApplicationService(
                new ReportAccessPolicy(), definitions, schedules, executions, schedulePort,
                canonicalJson, Clock.fixed(NOW, ZoneOffset.UTC), () -> 901L,
                ReportNotificationPort.noop(), () -> routeAuthority);
        SecurityContext caller = context(Set.of("report:schedule:write"));
        var identity = ReportExecutionApplicationService.identity(caller, "monthly-sales");
        var reference = ReportRouteTestFixture.prepared(1L, 202L, 306L, 101L, "monthly-sales");
        var selected = ReportRouteTestFixture.decision(identity, reference, "a".repeat(64), 2L);
        when(definitions.findById(1L, 101L)).thenReturn(Optional.of(definition()));
        when(schedulePort.create(any(), any())).thenReturn(
                new ReportSchedulePort.CreatedReportScheduleTrigger(801L, null));
        when(schedulePort.enable(any(), eq(801L))).thenReturn(
                new ReportSchedulePort.UpdatedReportScheduleTrigger(NOW.plusSeconds(3600)));
        when(routeAuthority.resolve(caller, identity, RouteModels.Mode.FOLLOW, null)).thenReturn(selected);
        when(routeAuthority.bind(eq(caller), eq(identity), eq(RouteModels.Mode.FIXED), eq(reference),
                eq("report-schedule:901:0"), anyString())).thenAnswer(call -> ReportRouteTestFixture.binding(
                        caller, identity, 303L, reference, "a".repeat(64), 2L,
                        call.getArgument(4), call.getArgument(5)));

        ReportSchedule created = routedService.create(caller, createCommand(null));

        assertThat(created.selectionMode()).isEqualTo(ReportSchedule.SelectionMode.FIXED);
        assertThat(created.reportVersionId()).isEqualTo(202L);
        assertThat(created.routeBindingId()).isEqualTo(303L);
        verify(routeAuthority).resolve(caller, identity, RouteModels.Mode.FOLLOW, null);
        verify(routeAuthority).bind(eq(caller), eq(identity), eq(RouteModels.Mode.FIXED), eq(reference),
                eq("report-schedule:901:0"), org.mockito.ArgumentMatchers.matches("[a-f0-9]{64}"));
        verify(schedules).insert(created);
    }

    @Test
    void updateSchedulePreservesStoredPrincipalAndSynchronizesEnabledState() {
        ReportSchedule current = schedule(ReportScheduleStatus.ENABLED, 3L);
        when(schedules.findById(9L, 1L, 901L)).thenReturn(Optional.of(current));
        when(schedules.update(any())).thenReturn(true);
        when(schedulePort.update(any(), any())).thenReturn(
                new ReportSchedulePort.UpdatedReportScheduleTrigger(NOW.plusSeconds(7200)));
        when(schedulePort.disable(any(), eq(801L))).thenReturn(
                new ReportSchedulePort.UpdatedReportScheduleTrigger(null));

        ReportSchedule result = service.update(context(Set.of("report:schedule:write")),
                new UpdateReportScheduleCommand(
                        101L, 901L, null, "Weekday sales", "0 30 8 * * MON-FRI", "Asia/Shanghai",
                        Map.of("region", ReportScalar.text("HK")), JsonNodeFactory.instance.objectNode(),
                        JsonNodeFactory.instance.objectNode(), false));

        assertThat(result.executionPrincipalId()).isEqualTo(1001L);
        assertThat(result.reportVersionId()).isEqualTo(current.reportVersionId());
        assertThat(result.routeBindingId()).isEqualTo(current.routeBindingId());
        assertThat(result.status()).isEqualTo(ReportScheduleStatus.DISABLED);
        assertThat(result.nextTriggerAt()).isNull();
        assertThat(result.versionNo()).isEqualTo(4L);
        verify(schedulePort).disable(any(), eq(801L));
    }

    @Test
    void enableSchedulePersistsNextTriggerReturnedBySchedulePort() {
        ReportSchedule current = schedule(ReportScheduleStatus.DISABLED, 3L);
        when(schedules.findById(9L, 1L, 901L)).thenReturn(Optional.of(current));
        when(schedulePort.enable(any(), eq(801L))).thenReturn(
                new ReportSchedulePort.UpdatedReportScheduleTrigger(NOW.plusSeconds(5400)));
        when(schedules.update(any())).thenReturn(true);

        ReportSchedule result = service.enable(context(Set.of("report:schedule:write")), 101L, 901L);

        assertThat(result.status()).isEqualTo(ReportScheduleStatus.ENABLED);
        assertThat(result.nextTriggerAt()).isEqualTo(NOW.plusSeconds(5400));
    }

    @Test
    void disableSchedulePublishesFullNotificationContext() {
        RecordingReportNotificationPort notifications = new RecordingReportNotificationPort();
        ReportScheduleApplicationService notifyingService = new ReportScheduleApplicationService(
                new ReportAccessPolicy(), definitions, schedules, executions, schedulePort,
                canonicalJson, Clock.fixed(NOW, ZoneOffset.UTC), () -> 901L, notifications, () -> routes);
        ReportSchedule current = schedule(ReportScheduleStatus.ENABLED, 3L);
        when(schedules.findById(9L, 1L, 901L)).thenReturn(Optional.of(current));
        when(schedulePort.disable(any(), eq(801L))).thenReturn(
                new ReportSchedulePort.UpdatedReportScheduleTrigger(null));
        when(schedules.update(any())).thenReturn(true);

        ReportSchedule disabled = notifyingService.disable(
                context(Set.of("report:schedule:write")), 101L, 901L);

        assertThat(disabled.status()).isEqualTo(ReportScheduleStatus.DISABLED);
        assertThat(notifications.events).hasSize(1);
        assertThat(notifications.events.getFirst().eventType()).isEqualTo("report.schedule.disabled");
        assertThat(notifications.contexts.getFirst().values())
                .containsEntry("tenantId", "9")
                .containsEntry("sourceAppId", "1")
                .containsEntry("sourceAppCode", "app-one")
                .containsEntry("sourceAppName", "App One")
                .containsEntry("sourceAppVersion", "0")
                .containsEntry("principalType", "SYS_USER")
                .containsEntry("principalId", "1001")
                .containsEntry("principalName", "Scheduler owner")
                .containsEntry("traceId", "trace-1");
        assertThat(notifications.events.getFirst().payload())
                .containsEntry("reportDefinitionId", 101L)
                .containsEntry("reportCode", "monthly-sales")
                .containsEntry("status", "DISABLED")
                .containsEntry("executionPrincipalId", 1001L)
                .containsEntry("traceId", "trace-1")
                .doesNotContainKeys("parameters", "rows", "fileCode", "fileUrl", "sql", "token");
    }

    @Test
    void listSchedulesUsesExecutionReadPermissionAndReportsRepositoryTotal() {
        when(definitions.findById(1L, 101L)).thenReturn(Optional.of(definition()));
        when(schedules.page(9L, 1L, 101L, 20, 0)).thenReturn(List.of(schedule(ReportScheduleStatus.ENABLED, 3L)));
        when(schedules.count(9L, 1L, 101L)).thenReturn(37L);

        ReportScheduleApplicationService.SchedulePage page = service.list(
                context(Set.of("report:execution:read")), 101L, 20, 0);

        assertThat(page.items()).hasSize(1);
        assertThat(page.total()).isEqualTo(37L);
    }

    @Test
    void listSchedulesWithoutReportFilterReturnsAllTenantSchedules() {
        when(schedules.page(9L, 1L, null, 20, 0)).thenReturn(List.of(schedule(ReportScheduleStatus.ENABLED, 3L)));
        when(schedules.count(9L, 1L, null)).thenReturn(41L);

        ReportScheduleApplicationService.SchedulePage page = service.list(
                context(Set.of("report:execution:read")), null, 20, 0);

        assertThat(page.items()).hasSize(1);
        assertThat(page.total()).isEqualTo(41L);
        verify(definitions, never()).findById(any(), any());
    }

    @Test
    void manualTriggerUsesScheduleWriteWithoutRequiringExecutionRead() {
        SecurityContext context = context(Set.of("report:schedule:write"));
        when(schedules.findById(9L, 1L, 901L)).thenReturn(Optional.of(schedule(ReportScheduleStatus.DISABLED, 3L)));
        when(schedulePort.trigger(context, 801L)).thenReturn(701L);
        when(executions.findById(1L, 9L, 701L)).thenReturn(Optional.of(execution()));

        ReportExecution result = service.trigger(context, 101L, 901L);

        assertThat(result.id()).isEqualTo(701L);
        verify(schedulePort).trigger(context, 801L);
    }

    @Test
    void scheduleWritesRejectCallersWithoutScheduleWritePermission() {
        SecurityContext context = context(Set.of("report:execution:run", "report:execution:read"));

        assertThatThrownBy(() -> service.create(context, createCommand(null)))
                .hasMessageContaining("REPORT_FORBIDDEN");
        assertThatThrownBy(() -> service.trigger(context, 101L, 901L))
                .hasMessageContaining("REPORT_FORBIDDEN");

        verify(schedulePort, never()).create(any(), any());
        verify(schedulePort, never()).trigger(any(), any());
    }

    private static CreateReportScheduleCommand createCommand(Long versionId) {
        return new CreateReportScheduleCommand(
                101L, versionId, "Daily sales", "0 0 9 * * *", "Asia/Shanghai",
                Map.of("region", ReportScalar.text("HK")), JsonNodeFactory.instance.objectNode(),
                JsonNodeFactory.instance.objectNode(), true);
    }

    private static ReportDefinition definition() {
        return new ReportDefinition(
                101L, 1L, "monthly-sales", "Monthly sales", null,
                true, null, 201L, 1001L, 1001L, 0L, NOW, NOW, null);
    }

    private ReportSchedule schedule(ReportScheduleStatus status, long versionNo) {
        return new ReportSchedule(
                901L, 9L, 1L, 101L, "monthly-sales", 201L, ReportSchedule.SelectionMode.FIXED, 900L, 801L,
                "Daily sales", "Asia/Shanghai", "0 0 9 * * *",
                canonicalJson.tree(Map.of("region", ReportScalar.text("HK"))), 1001L,
                JsonNodeFactory.instance.objectNode(), JsonNodeFactory.instance.objectNode(), status,
                null, null, null, NOW.plusSeconds(3600), 1001L, 1001L, NOW, NOW, versionNo);
    }

    private static ReportExecution execution() {
        return ReportExecution.queue(
                701L, 1L, 9L, 101L, 201L, 1001L, 1001L, 7001L,
                "schedule:901:6001", ReportTriggerType.SCHEDULED,
                new ReportParameterEnvelope(Map.of()),
                "parameter-digest", "scope-digest", "security-digest", "plan-digest", NOW, 900L);
    }

    private static SecurityContext context(Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(9L, "tenant-9", "PLATFORM", "Tenant 9", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Scheduler owner", "INTERNAL"),
                Set.of(), permissions, List.of(), "trace-1").withSessionId(77L);
    }

    private static final class RecordingReportNotificationPort implements ReportNotificationPort {
        private final List<EventContext> contexts = new ArrayList<>();
        private final List<ReportingNotificationEvent> events = new ArrayList<>();

        @Override
        public void publish(EventContext context, ReportingNotificationEvent event) {
            contexts.add(context);
            events.add(event);
        }
    }
}
