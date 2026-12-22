package io.saasforge.reporting.application.schedule;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;

import io.saasforge.reporting.application.port.ReportPrincipalContextPort;
import io.saasforge.reporting.application.port.ReportScheduleRepository;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.schedule.ReportSchedule;
import io.saasforge.reporting.domain.schedule.ReportScheduleStatus;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public class ReportScheduledExecutionService {

    private final ReportScheduleRepository schedules;
    private final ReportPrincipalContextPort principals;
    private final ReportExecutionApplicationService executions;
    private final ReportAccessPolicy accessPolicy;
    private final ReportCanonicalJson canonicalJson;

    public ReportScheduledExecutionService(
            ReportScheduleRepository schedules,
            ReportPrincipalContextPort principals,
            ReportExecutionApplicationService executions,
            ReportAccessPolicy accessPolicy,
            ReportCanonicalJson canonicalJson
    ) {
        this.schedules = Objects.requireNonNull(schedules, "schedules");
        this.principals = Objects.requireNonNull(principals, "principals");
        this.executions = Objects.requireNonNull(executions, "executions");
        this.accessPolicy = Objects.requireNonNull(accessPolicy, "accessPolicy");
        this.canonicalJson = Objects.requireNonNull(canonicalJson, "canonicalJson");

    }

    @Transactional
    public ReportExecution execute(ScheduledTrigger trigger) {
        Objects.requireNonNull(trigger, "trigger");
        ReportSchedule schedule = schedules.findById(
                        trigger.tenantId(), trigger.sourceAppId(), trigger.reportScheduleId())
                .filter(value -> Objects.equals(value.reportDefinitionId(), trigger.reportDefinitionId()))
                .filter(value -> Objects.equals(value.reportCode(), trigger.reportCode()))
                .orElseThrow(ReportScheduledExecutionService::notFound);
        if (!trigger.manual() && schedule.status() != ReportScheduleStatus.ENABLED) {
            throw notFound();
        }

        SecurityContext context = principals.reloadAndAuthorize(
                schedule.sourceAppId(), trigger.sourceAppCode(), schedule.tenantId(),
                schedule.executionPrincipalId());
        accessPolicy.requireScheduledExecution(context);
        ReportScheduleParameters stored = canonicalJson.read(
                canonicalJson.tree(Map.of("parameters", schedule.parameters())), ReportScheduleParameters.class);
        String idempotencyKey = "schedule:" + schedule.id() + ":" + trigger.triggerRecordId();
        ReportExecutionApplicationService.SubmitReportCommand command =
                new ReportExecutionApplicationService.SubmitReportCommand(
                        schedule.reportCode(),
                        schedule.routeBindingId() == null ? schedule.reportVersionId() : null,
                        stored.parameters(), idempotencyKey, ReportTriggerType.SCHEDULED);
        ReportExecution execution = executions.submitScheduled(context, schedule, command);

        ReportSchedule updated = new ReportSchedule(
                schedule.id(), schedule.tenantId(), schedule.sourceAppId(), schedule.reportDefinitionId(),
                schedule.reportCode(), schedule.reportVersionId(), schedule.selectionMode(),
                schedule.routeBindingId(), schedule.scheduledTaskScheduleId(),
                schedule.scheduleName(), schedule.timezone(), schedule.cronExpression(), schedule.parameters(),
                schedule.executionPrincipalId(), schedule.notificationPolicy(), schedule.sharePolicy(),
                schedule.status(), execution.id(), schedule.lastSnapshotId(), trigger.triggeredAt(),
                trigger.nextTriggerAt(), schedule.createdBy(), schedule.updatedBy(), schedule.createdAt(),
                trigger.triggeredAt(), schedule.versionNo() + 1);
        if (!schedules.update(updated)) {
            throw new ReportingRuntimeException(
                    ReportingErrorCode.OPTIMISTIC_LOCK,
                    ReportingErrorCode.OPTIMISTIC_LOCK.externalCode());
        }
        return execution;
    }

    private static ReportingRuntimeException notFound() {
        return new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, ReportingErrorCode.NOT_FOUND.externalCode());
    }

    public record ScheduledTrigger(
            Long reportScheduleId,
            Long reportDefinitionId,
            String reportCode,
            Long tenantId,
            Long sourceAppId,
            String sourceAppCode,
            Long triggerRecordId,
            Instant triggeredAt,
            Instant nextTriggerAt,
            boolean manual
    ) { }
}
