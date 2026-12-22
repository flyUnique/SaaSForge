package io.saasforge.reporting.application.schedule;

import tools.jackson.databind.JsonNode;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingEventContexts;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;

import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportSchedulePort;
import io.saasforge.reporting.application.port.ReportScheduleRepository;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.schedule.ReportSchedule;
import io.saasforge.reporting.domain.schedule.ReportScheduleStatus;
import io.saasforge.reporting.domain.event.ReportingEventPayloads;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import io.saasforge.reporting.application.port.ReportReferenceAdmissionPort;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

public class ReportScheduleApplicationService {

    private final ReportAccessPolicy access;
    private final ReportDefinitionRepository definitions;
    private final ReportScheduleRepository schedules;
    private final ReportExecutionRepository executions;
    private final ReportSchedulePort schedulePort;
    private final ReportCanonicalJson canonicalJson;
    private final Clock clock;
    private final Supplier<ReportReferenceAdmissionPort> referenceAdmission;
    private final LongSupplier ids;
    private final ReportNotificationPort notifications;
    private final java.util.function.Supplier<io.saasforge.metadatarelease.core.routing.RouteService> routes;





    public ReportScheduleApplicationService(
            ReportAccessPolicy access,
            ReportDefinitionRepository definitions,
            ReportScheduleRepository schedules,
            ReportExecutionRepository executions,
            ReportSchedulePort schedulePort,
            ReportCanonicalJson canonicalJson,
            Clock clock,
            LongSupplier ids,
            ReportNotificationPort notifications,
            java.util.function.Supplier<io.saasforge.metadatarelease.core.routing.RouteService> routes
    ) {
        this(access, definitions, schedules, executions, schedulePort, canonicalJson, clock, ids, notifications, routes, () -> null);
    }

    public ReportScheduleApplicationService(
            ReportAccessPolicy access,
            ReportDefinitionRepository definitions,
            ReportScheduleRepository schedules,
            ReportExecutionRepository executions,
            ReportSchedulePort schedulePort,
            ReportCanonicalJson canonicalJson,
            Clock clock,
            LongSupplier ids,
            ReportNotificationPort notifications,
            java.util.function.Supplier<io.saasforge.metadatarelease.core.routing.RouteService> routes,
            Supplier<ReportReferenceAdmissionPort> referenceAdmission
    ) {
        this.access = Objects.requireNonNull(access, "access");
        this.definitions = Objects.requireNonNull(definitions, "definitions");
        this.schedules = Objects.requireNonNull(schedules, "schedules");
        this.executions = Objects.requireNonNull(executions, "executions");
        this.schedulePort = Objects.requireNonNull(schedulePort, "schedulePort");
        this.canonicalJson = Objects.requireNonNull(canonicalJson, "canonicalJson");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.routes=Objects.requireNonNull(routes,"routes");

        this.referenceAdmission = Objects.requireNonNull(referenceAdmission, "referenceAdmission");
    }

    @Transactional
    public ReportSchedule create(SecurityContext context, CreateReportScheduleCommand command) {
        access.requireRuntime(context, ReportingPermissionCodes.SCHEDULE_WRITE);
        Objects.requireNonNull(command, "command");
        ReportDefinition definition = definition(context, command.reportDefinitionId());
        Long scheduleId = ids.getAsLong();
        ReleaseChoice release = releaseChoice(
                context, definition.code(), scheduleId, requiredMode(command.selectionMode()),
                command.reportVersionId(), null, 0L);
        if (command.enabled()) lockReference(context, release.reportVersionId());
        Map<String, Object> payload = payload(scheduleId, definition.id(), definition.code(), context.appCode());
        ReportSchedulePort.CreatedReportScheduleTrigger created = schedulePort.create(
                context,
                new ReportSchedulePort.CreateReportScheduleTriggerRequest(
                        definition.id(), context.appCode(), "report-schedule-" + scheduleId,
                        command.scheduleName(), command.cronExpression(), command.timezone(), payload));
        Instant nextTriggerAt = created.nextTriggerAt();
        if (command.enabled()) {
            nextTriggerAt = schedulePort.enable(context, created.scheduledTaskScheduleId()).nextTriggerAt();
        }

        Instant now = clock.instant();
        ReportSchedule schedule = new ReportSchedule(
                scheduleId, context.tenantId(), context.appId(), definition.id(), definition.code(),
                release.reportVersionId(), release.selectionMode(), release.routeBindingId(),
                created.scheduledTaskScheduleId(), command.scheduleName(),
                command.timezone(), command.cronExpression(), parameters(command.parameters()),
                context.actor().actorId(), command.notificationPolicy(), command.sharePolicy(),
                command.enabled() ? ReportScheduleStatus.ENABLED : ReportScheduleStatus.DISABLED,
                null, null, null, nextTriggerAt, context.actor().actorId(),
                context.actor().actorId(), now, now, 0L);
        schedules.insert(schedule);
        return schedule;
    }

    @Transactional
    public ReportSchedule update(SecurityContext context, UpdateReportScheduleCommand command) {
        access.requireRuntime(context, ReportingPermissionCodes.SCHEDULE_WRITE);
        Objects.requireNonNull(command, "command");
        ReportSchedule current = schedule(context, command.reportDefinitionId(), command.scheduleId());
        ReleaseChoice release = releaseChoice(
                context, current.reportCode(), current.id(), requiredMode(command.selectionMode()),
                command.reportVersionId(), current, current.versionNo() + 1);
        if (command.enabled()) lockReference(context, release.reportVersionId());
        ReportSchedulePort.UpdatedReportScheduleTrigger updatedTrigger = schedulePort.update(
                context,
                new ReportSchedulePort.UpdateReportScheduleTriggerRequest(
                        current.scheduledTaskScheduleId(), command.scheduleName(), command.cronExpression(),
                        command.timezone(), payload(current.id(), current.reportDefinitionId(),
                        current.reportCode(), context.appCode())));
        Instant nextTriggerAt = setTriggerStatus(context, current.scheduledTaskScheduleId(), command.enabled(),
                updatedTrigger.nextTriggerAt());
        ReportSchedule updated = new ReportSchedule(
                current.id(), current.tenantId(), current.sourceAppId(), current.reportDefinitionId(),
                current.reportCode(), release.reportVersionId(), release.selectionMode(), release.routeBindingId(),
                current.scheduledTaskScheduleId(),
                command.scheduleName(), command.timezone(), command.cronExpression(),
                parameters(command.parameters()), current.executionPrincipalId(),
                command.notificationPolicy(), command.sharePolicy(),
                command.enabled() ? ReportScheduleStatus.ENABLED : ReportScheduleStatus.DISABLED,
                current.lastExecutionId(), current.lastSnapshotId(), current.lastTriggerAt(),
                nextTriggerAt, current.createdBy(), context.actor().actorId(),
                current.createdAt(), clock.instant(), current.versionNo() + 1);
        updatePersisted(updated);
        publishDisabled(context, current, updated);
        return updated;
    }

    @Transactional(readOnly = true)
    public ReportSchedule get(SecurityContext context, Long reportDefinitionId, Long scheduleId) {
        access.requireRuntime(context, ReportingPermissionCodes.EXECUTION_READ);
        return schedule(context, reportDefinitionId, scheduleId);
    }

    @Transactional(readOnly = true)
    public SchedulePage list(SecurityContext context, Long reportDefinitionId, int limit, long offset) {
        access.requireRuntime(context, ReportingPermissionCodes.EXECUTION_READ);
        if (limit < 1 || limit > 200 || offset < 0) {
            throw error(ReportingErrorCode.INVALID_REQUEST);
        }
        if (reportDefinitionId != null) {
            definition(context, reportDefinitionId);
        }
        return new SchedulePage(
                schedules.page(context.tenantId(), context.appId(), reportDefinitionId, limit, offset),
                schedules.count(context.tenantId(), context.appId(), reportDefinitionId));
    }

    @Transactional
    public ReportSchedule enable(SecurityContext context, Long reportDefinitionId, Long scheduleId) {
        return changeStatus(context, reportDefinitionId, scheduleId, true);
    }

    @Transactional
    public ReportSchedule disable(SecurityContext context, Long reportDefinitionId, Long scheduleId) {
        return changeStatus(context, reportDefinitionId, scheduleId, false);
    }

    @Transactional
    public ReportExecution trigger(SecurityContext context, Long reportDefinitionId, Long scheduleId) {
        access.requireRuntime(context, ReportingPermissionCodes.SCHEDULE_WRITE);
        ReportSchedule schedule = schedule(context, reportDefinitionId, scheduleId);
        Long executionId = schedulePort.trigger(context, schedule.scheduledTaskScheduleId());
        return executions.findById(context.appId(), context.tenantId(), executionId)
                .orElseThrow(ReportScheduleApplicationService::notFound);
    }

    private ReportSchedule changeStatus(
            SecurityContext context,
            Long reportDefinitionId,
            Long scheduleId,
            boolean enabled
    ) {
        access.requireRuntime(context, ReportingPermissionCodes.SCHEDULE_WRITE);
        ReportSchedule current = schedule(context, reportDefinitionId, scheduleId);
        if (enabled) lockReference(context, current.reportVersionId());
        Instant nextTriggerAt = setTriggerStatus(context, current.scheduledTaskScheduleId(), enabled,
                current.nextTriggerAt());
        ReportSchedule updated = new ReportSchedule(
                current.id(), current.tenantId(), current.sourceAppId(), current.reportDefinitionId(),
                current.reportCode(), current.reportVersionId(), current.selectionMode(), current.routeBindingId(),
                current.scheduledTaskScheduleId(),
                current.scheduleName(), current.timezone(), current.cronExpression(), current.parameters(),
                current.executionPrincipalId(), current.notificationPolicy(), current.sharePolicy(),
                enabled ? ReportScheduleStatus.ENABLED : ReportScheduleStatus.DISABLED,
                current.lastExecutionId(), current.lastSnapshotId(), current.lastTriggerAt(), nextTriggerAt,
                current.createdBy(), context.actor().actorId(), current.createdAt(), clock.instant(),
                current.versionNo() + 1);
        updatePersisted(updated);
        publishDisabled(context, current, updated);
        return updated;
    }

    private void lockReference(SecurityContext context, Long versionId) {
        var admission = referenceAdmission.get();
        if (versionId != null && admission != null) admission.lockAndVerify(context, versionId);
    }

    private Instant setTriggerStatus(
            SecurityContext context,
            Long triggerId,
            boolean enabled,
            Instant fallbackNextTriggerAt
    ) {
        if (enabled) {
            Instant nextTriggerAt = schedulePort.enable(context, triggerId).nextTriggerAt();
            return nextTriggerAt == null ? fallbackNextTriggerAt : nextTriggerAt;
        }
        return schedulePort.disable(context, triggerId).nextTriggerAt();
    }

    private ReportDefinition definition(SecurityContext context, Long reportDefinitionId) {
        return definitions.findById(context.appId(), reportDefinitionId)
                .orElseThrow(ReportScheduleApplicationService::notFound);
    }

    private ReportSchedule schedule(SecurityContext context, Long reportDefinitionId, Long scheduleId) {
        ReportSchedule schedule = schedules.findById(context.tenantId(), context.appId(), scheduleId)
                .orElseThrow(ReportScheduleApplicationService::notFound);
        if (!Objects.equals(schedule.reportDefinitionId(), reportDefinitionId)) {
            throw notFound();
        }
        return schedule;
    }

    private void updatePersisted(ReportSchedule schedule) {
        if (!schedules.update(schedule)) {
            throw error(ReportingErrorCode.OPTIMISTIC_LOCK);
        }
    }

    private void publishDisabled(SecurityContext context, ReportSchedule current, ReportSchedule updated) {
        if (current.status() == ReportScheduleStatus.ENABLED && updated.status() == ReportScheduleStatus.DISABLED) {
            String eventTraceId = ReportingEventContexts.effectiveTraceId(context.traceId());
            notifications.publish(ReportingEventContexts.from(context),
                    ReportingEventPayloads.scheduleDisabled(updated, null, eventTraceId));
        }
    }

    private ReleaseChoice releaseChoice(
            SecurityContext context,
            String reportCode,
            Long scheduleId,
            ReportSchedule.SelectionMode selectionMode,
            Long requestedVersionId,
            ReportSchedule current,
            long revision
    ) {
        if(selectionMode==ReportSchedule.SelectionMode.FOLLOW) {
            if(requestedVersionId!=null) throw error(ReportingErrorCode.INVALID_REQUEST);
            return new ReleaseChoice(selectionMode,null,null);
        }
        if(current!=null && current.selectionMode()==ReportSchedule.SelectionMode.FIXED && current.routeBindingId()!=null
                && (requestedVersionId==null || requestedVersionId.equals(current.reportVersionId()))) {
            return new ReleaseChoice(selectionMode,current.reportVersionId(),current.routeBindingId());
        }
        var authority=Objects.requireNonNull(routes.get(),"REPORT_ROUTE_AUTHORITY_REQUIRED");
        var identity=io.saasforge.reporting.application.execution.ReportExecutionApplicationService.identity(context,reportCode);
        var reference=requestedVersionId==null ? io.saasforge.reporting.application.common.ReportRouteErrors.selection(()->authority.resolve(context,identity,io.saasforge.metadatarelease.core.routing.RouteModels.Mode.FOLLOW,null).version().reference())
                : io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference.nativeVersion(requestedVersionId.toString());
        var binding=authority.bind(context,identity,io.saasforge.metadatarelease.core.routing.RouteModels.Mode.FIXED,reference,
                "report-schedule:"+scheduleId+":"+revision,
                new io.saasforge.metadatarelease.core.json.PortableArtifactJson().digestValue(Map.of("scheduleId",scheduleId.toString(),"revision",Long.toString(revision),"triggerType","SCHEDULED")));
        return new ReleaseChoice(selectionMode,Long.valueOf(binding.decision().version().version()),binding.id());
    }

    private static ReportSchedule.SelectionMode requiredMode(ReportSchedule.SelectionMode value) {
        return value == null ? ReportSchedule.SelectionMode.FIXED : value;
    }

    private JsonNode parameters(Map<String, ReportScalar> values) {
        return canonicalJson.tree(new ReportScheduleParameters(values)).get("parameters");
    }

    private static Map<String, Object> payload(
            Long scheduleId,
            Long reportDefinitionId,
            String reportCode,
            String sourceAppCode
    ) {
        return Map.of(
                "reportScheduleId", scheduleId.toString(),
                "reportDefinitionId", reportDefinitionId.toString(),
                "reportCode", reportCode,
                "sourceAppCode", sourceAppCode);
    }

    private static ReportingRuntimeException notFound() {
        return error(ReportingErrorCode.NOT_FOUND);
    }

    private static ReportingRuntimeException error(ReportingErrorCode code) {
        return new ReportingRuntimeException(code, code.externalCode());
    }

    public record SchedulePage(List<ReportSchedule> items, long total) {
        public SchedulePage {
            items = List.copyOf(items);
        }
    }

    private record ReleaseChoice(
            ReportSchedule.SelectionMode selectionMode,
            Long reportVersionId,
            Long routeBindingId
    ) {
    }
}
