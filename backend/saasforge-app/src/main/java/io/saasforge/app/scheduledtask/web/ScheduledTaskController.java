package io.saasforge.app.scheduledtask.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.error.ApplicationException;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.error.ErrorType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskClusterPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskConcurrencyPolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExternalSyncStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskMisfirePolicy;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedule;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulePageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecordPage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecordPageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;
import io.saasforge.scheduledtask.core.service.CreateScheduledTaskScheduleCommand;
import io.saasforge.scheduledtask.core.service.ScheduledTaskDefinitionService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskRequester;
import io.saasforge.scheduledtask.core.service.ScheduledTaskScheduleService;
import io.saasforge.scheduledtask.core.service.ScheduledTaskTriggerOrchestrator;
import io.saasforge.scheduledtask.core.service.TriggerScheduledTaskCommand;
import io.saasforge.scheduledtask.core.service.UpdateScheduledTaskScheduleCommand;
import io.saasforge.scheduledtask.port.ScheduledTaskSchedulerAdapter;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/scheduled-tasks")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ScheduledTaskController {

    private static final String DEFINITION_RESOURCE = "scheduled-task:definition";
    private static final String SCHEDULE_RESOURCE = "scheduled-task:schedule";
    private static final String TRIGGER_RESOURCE = "scheduled-task:trigger";

    private final ScheduledTaskDefinitionService definitions;
    private final ScheduledTaskScheduleService schedules;
    private final ScheduledTaskTriggerOrchestrator triggerOrchestrator;
    private final ScheduledTaskTriggerRecordRepository triggerRecords;
    private final List<ScheduledTaskSchedulerAdapter> schedulerAdapters;
    private final Clock clock;
    private final io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity nodeIdentity;

    public ScheduledTaskController(
            ScheduledTaskDefinitionService definitions,
            ScheduledTaskScheduleService schedules,
            ScheduledTaskTriggerOrchestrator triggerOrchestrator,
            ScheduledTaskTriggerRecordRepository triggerRecords,
            List<ScheduledTaskSchedulerAdapter> schedulerAdapters,
            Clock clock,
            io.saasforge.scheduledtask.core.service.ScheduledTaskNodeIdentity nodeIdentity
    ) {
        this.definitions = definitions;
        this.schedules = schedules;
        this.triggerOrchestrator = triggerOrchestrator;
        this.triggerRecords = triggerRecords;
        this.schedulerAdapters = List.copyOf(schedulerAdapters);
        this.clock = clock;
        this.nodeIdentity = Objects.requireNonNull(nodeIdentity, "nodeIdentity");
    }

    @GetMapping("/definitions")
    @RequirePermission(
            permissionCode = "scheduled-task:definition:read",
            resourceCode = DEFINITION_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<List<ScheduledTaskDefinitionResponse>> listDefinitions() {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(definitions.listActive(context.appId()).stream()
                .map(ScheduledTaskDefinitionResponse::from)
                .toList());
    }

    @GetMapping("/definitions/page")
    @RequirePermission(
            permissionCode = "scheduled-task:definition:read",
            resourceCode = DEFINITION_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<ScheduledTaskDefinitionResponse>> pageDefinitions(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) ScheduledTaskDefinitionStatus status,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        ScheduledTaskDefinitionPage page = definitions.page(new ScheduledTaskDefinitionPageQuery(
                context.appId(),
                keyword,
                status,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(
                page.items().stream().map(ScheduledTaskDefinitionResponse::from).toList(),
                page.total(),
                pageRequest
        ));
    }

    @PostMapping("/definitions/{definitionId}/activate")
    @RequirePermission(
            permissionCode = "scheduled-task:definition:write",
            resourceCode = DEFINITION_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ScheduledTaskDefinitionResponse> activateDefinition(@PathVariable Long definitionId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(ScheduledTaskDefinitionResponse.from(definitions.activate(context, definitionId)));
    }

    @PostMapping("/definitions/{definitionId}/disable")
    @RequirePermission(
            permissionCode = "scheduled-task:definition:write",
            resourceCode = DEFINITION_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ScheduledTaskDefinitionResponse> disableDefinition(@PathVariable Long definitionId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(ScheduledTaskDefinitionResponse.from(definitions.disable(context, definitionId)));
    }

    @PutMapping("/definitions/{definitionId}/scope")
    @RequirePermission(permissionCode = "scheduled-task:definition:write",
            resourceCode = DEFINITION_RESOURCE, scope = DataScopeType.ALL)
    public WebResponse<ScheduledTaskDefinitionResponse> changeDefinitionScope(
            @PathVariable Long definitionId, @RequestBody DefinitionScopeRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(ScheduledTaskDefinitionResponse.from(definitions.changeScope(
                context, definitionId, request.metadataScope(), request.versionNo())));
    }

    private record DefinitionScopeRequest(
            @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"})
            MetadataScope metadataScope, long versionNo
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
        private DefinitionScopeRequest {
            Objects.requireNonNull(metadataScope, "metadataScope must not be null");
            if (versionNo < 0) {
                throw new IllegalArgumentException("versionNo must not be negative");
            }
        }
    }

    @GetMapping("/schedules")
    @RequirePermission(
            permissionCode = "scheduled-task:schedule:read",
            resourceCode = SCHEDULE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<ScheduledTaskScheduleResponse>> pageSchedules(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) ScheduledTaskSchedulerType schedulerType,
            @RequestParam(required = false) String definitionCode,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        ScheduledTaskSchedulePage page = schedules.page(new ScheduledTaskSchedulePageQuery(
                context.tenantId(),
                context.appId(),
                keyword,
                enabled,
                schedulerType,
                definitionCode,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(
                page.items().stream().map(ScheduledTaskScheduleResponse::from).toList(),
                page.total(),
                pageRequest
        ));
    }

    @PostMapping("/schedules")
    @RequirePermission(
            permissionCode = "scheduled-task:schedule:write",
            resourceCode = SCHEDULE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ScheduledTaskScheduleResponse> createSchedule(@RequestBody ScheduleRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        ScheduledTaskDefinition definition = definitions.get(context.appId(), request.definitionId());
        ScheduledTaskSchedule schedule = schedules.createSchedule(
                request.toCreateCommand(context, definitions.executionScope(definition), request.payload(context, definition, null)));
        refreshScheduler(schedule);
        return WebResponse.success(ScheduledTaskScheduleResponse.from(schedule));
    }

    @PutMapping("/schedules/{scheduleId}")
    @RequirePermission(
            permissionCode = "scheduled-task:schedule:write",
            resourceCode = SCHEDULE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ScheduledTaskScheduleResponse> updateSchedule(
            @PathVariable Long scheduleId,
            @RequestBody ScheduleRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        ScheduledTaskSchedule current = schedules.getVisible(context.tenantId(), context.appId(), scheduleId);
        ScheduledTaskDefinition definition = definitions.get(context.appId(), current.definitionId());
        ScheduledTaskSchedule schedule = schedules.updateSchedule(request.toUpdateCommand(context.tenantId(), scheduleId, request.payload(context, definition, current)));
        refreshScheduler(schedule);
        return WebResponse.success(ScheduledTaskScheduleResponse.from(schedule));
    }

    @PostMapping("/schedules/{scheduleId}/enable")
    @RequirePermission(
            permissionCode = "scheduled-task:schedule:write",
            resourceCode = SCHEDULE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ScheduledTaskScheduleResponse> enableSchedule(@PathVariable Long scheduleId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        schedules.getVisible(context.tenantId(), context.appId(), scheduleId);
        ScheduledTaskSchedule schedule = schedules.enable(context.tenantId(), scheduleId);
        refreshScheduler(schedule);
        return WebResponse.success(ScheduledTaskScheduleResponse.from(schedule));
    }

    @PostMapping("/schedules/{scheduleId}/disable")
    @RequirePermission(
            permissionCode = "scheduled-task:schedule:write",
            resourceCode = SCHEDULE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ScheduledTaskScheduleResponse> disableSchedule(@PathVariable Long scheduleId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        schedules.getVisible(context.tenantId(), context.appId(), scheduleId);
        ScheduledTaskSchedule schedule = schedules.disable(context.tenantId(), scheduleId);
        refreshScheduler(schedule);
        return WebResponse.success(ScheduledTaskScheduleResponse.from(schedule));
    }

    @PostMapping("/schedules/{scheduleId}/sync")
    @RequirePermission(
            permissionCode = "scheduled-task:schedule:write",
            resourceCode = SCHEDULE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ScheduledTaskScheduleResponse> syncSchedule(@PathVariable Long scheduleId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        ScheduledTaskSchedule schedule = schedules.getVisible(context.tenantId(), context.appId(), scheduleId);
        refreshScheduler(schedule);
        return WebResponse.success(ScheduledTaskScheduleResponse.from(schedule));
    }

    @DeleteMapping("/schedules/{scheduleId}")
    @RequirePermission(
            permissionCode = "scheduled-task:schedule:write",
            resourceCode = SCHEDULE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ScheduledTaskScheduleResponse> deleteSchedule(@PathVariable Long scheduleId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        schedules.getVisible(context.tenantId(), context.appId(), scheduleId);
        ScheduledTaskSchedule schedule = schedules.disable(context.tenantId(), scheduleId);
        refreshScheduler(schedule);
        return WebResponse.success(ScheduledTaskScheduleResponse.from(schedule));
    }

    @PostMapping("/schedules/{scheduleId}/trigger")
    @RequirePermission(
            permissionCode = "scheduled-task:schedule:trigger",
            resourceCode = SCHEDULE_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ScheduledTaskTriggerRecordResponse> triggerSchedule(@PathVariable Long scheduleId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        ScheduledTaskSchedule schedule = schedules.getVisible(context.tenantId(), context.appId(), scheduleId);
        Instant now = clock.instant();
        Long triggerRecordId = triggerOrchestrator.trigger(new TriggerScheduledTaskCommand(
                context.tenantId(),
                schedule.sourceAppId(),
                scheduleId,
                schedule.schedulerType(),
                ScheduledTaskTriggerType.MANUAL,
                now,
                null, nodeIdentity.nodeId(), "manual:" + java.util.UUID.randomUUID(), requester(context), schedule.executionScope()
        )).triggerRecordId();
        ScheduledTaskTriggerRecord record = triggerRecords.findById(context.tenantId(), triggerRecordId)
                .orElseThrow(() -> new IllegalStateException("scheduled task trigger record missing after trigger"));
        return WebResponse.success(ScheduledTaskTriggerRecordResponse.from(record));
    }

    @GetMapping("/triggers")
    @RequirePermission(
            permissionCode = "scheduled-task:trigger:read",
            resourceCode = TRIGGER_RESOURCE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<ScheduledTaskTriggerRecordResponse>> pageTriggers(
            @RequestParam(required = false) Long scheduleId,
            @RequestParam(required = false) ScheduledTaskTriggerStatus status,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        ScheduledTaskTriggerRecordPage page = triggerRecords.page(new ScheduledTaskTriggerRecordPageQuery(
                context.tenantId(),
                context.appId(),
                scheduleId,
                status,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(
                page.items().stream().map(ScheduledTaskTriggerRecordResponse::from).toList(),
                page.total(),
                pageRequest
        ));
    }

    private static ScheduledTaskRequester requester(SecurityContext context) {
        return new ScheduledTaskRequester(
                context.actor().actorType(),
                context.actor().actorId()
        );
    }

    private void refreshScheduler(ScheduledTaskSchedule schedule) {
        schedulerAdapters.forEach(adapter -> adapter.refresh(schedule));
    }

    private record ScheduleRequest(
            Long definitionId,
            String scheduleCode,
            String scheduleName,
            ScheduledTaskSchedulerType schedulerType,
            ScheduledTaskExecutionMode executionMode,
            ScheduledTaskTriggerType triggerType,
            String cronExpression,
            Integer fixedDelaySeconds,
            Integer fixedRateSeconds,
            String timezone,
            Map<String, Object> parameters,
            @Schema(type="string", pattern="[1-9][0-9]*") Object httpEndpointProfileId,
            ScheduledTaskClusterPolicy clusterPolicy,
            ScheduledTaskConcurrencyPolicy concurrencyPolicy,
            ScheduledTaskMisfirePolicy misfirePolicy,
            Integer maxAttempts,
            Integer timeoutSeconds
    ) {

        private CreateScheduledTaskScheduleCommand toCreateCommand(SecurityContext context, ExecutionScope executionScope, Map<String, Object> payload) {
            Objects.requireNonNull(definitionId, "definitionId must not be null");
            return new CreateScheduledTaskScheduleCommand(
                    context.tenantId(),
                    executionScope == ExecutionScope.PLATFORM ? null : context.appId(),
                    definitionId,
                    requireText(scheduleCode, "scheduleCode"),
                    requireText(scheduleName, "scheduleName"),
                    schedulerType,
                    defaultExecutionMode(),
                    scheduleType(),
                    cronExpression,
                    fixedDelay(),
                    defaultTimezone(),
                    payload,
                    defaultClusterPolicy(),
                    defaultConcurrencyPolicy(),
                    defaultMisfirePolicy(),
                    defaultMaxAttempts(),
                    timeout(),
                    executionScope
            );
        }

        private UpdateScheduledTaskScheduleCommand toUpdateCommand(Long tenantId, Long scheduleId, Map<String, Object> payload) {
            return new UpdateScheduledTaskScheduleCommand(
                    tenantId,
                    scheduleId,
                    requireText(scheduleName, "scheduleName"),
                    schedulerType,
                    defaultExecutionMode(),
                    scheduleType(),
                    cronExpression,
                    fixedDelay(),
                    defaultTimezone(),
                    payload,
                    defaultClusterPolicy(),
                    defaultConcurrencyPolicy(),
                    defaultMisfirePolicy(),
                    defaultMaxAttempts(),
                    timeout()
            );
        }

        private ScheduledTaskExecutionMode defaultExecutionMode() {
            return executionMode == null ? ScheduledTaskExecutionMode.ASYNC_JOB : executionMode;
        }

        private ScheduledTaskScheduleType scheduleType() {
            ScheduledTaskTriggerType effective = triggerType == null ? ScheduledTaskTriggerType.FIXED_DELAY : triggerType;
            return switch (effective) {
                case CRON -> ScheduledTaskScheduleType.CRON;
                case FIXED_DELAY -> ScheduledTaskScheduleType.FIXED_DELAY;
                case FIXED_RATE -> ScheduledTaskScheduleType.FIXED_RATE;
                case MANUAL -> throw new IllegalArgumentException("triggerType MANUAL cannot be used as schedule type");
            };
        }

        private Duration fixedDelay() {
            Integer seconds = scheduleType() == ScheduledTaskScheduleType.FIXED_RATE
                    ? fixedRateSeconds
                    : fixedDelaySeconds;
            if (scheduleType() == ScheduledTaskScheduleType.CRON) {
                return null;
            }
            if (seconds == null || seconds < 1) {
                throw new IllegalArgumentException("fixed schedule seconds must be positive");
            }
            return Duration.ofSeconds(seconds);
        }

        private String defaultTimezone() {
            return timezone == null || timezone.isBlank() ? "UTC" : timezone;
        }

        private Map<String, Object> payload(SecurityContext context, ScheduledTaskDefinition definition, ScheduledTaskSchedule current) {
            Map<String, Object> result = new java.util.LinkedHashMap<>(parameters == null ? Map.of() : parameters);
            if (definition.taskSource() == ScheduledTaskSource.HTTP_ENDPOINT) {
                String profileId = LongValueContract.positiveString(httpEndpointProfileId, "httpEndpointProfileId").toString();
                if ((current == null || !profileId.equals(current.payload().get("profileId")))
                        && !context.hasPermission("http-client:profile:read")) {
                    throw new ApplicationException(ErrorType.FORBIDDEN, "HTTP_PROFILE_READ_REQUIRED", "HTTP_PROFILE_READ_REQUIRED");
                }
                result.put("profileId", profileId);
            }
            return Map.copyOf(result);
        }

        private ScheduledTaskConcurrencyPolicy defaultConcurrencyPolicy() {
            return concurrencyPolicy == null ? ScheduledTaskConcurrencyPolicy.SKIP_IF_RUNNING : concurrencyPolicy;
        }

        private ScheduledTaskClusterPolicy defaultClusterPolicy() {
            return clusterPolicy == null ? ScheduledTaskClusterPolicy.SINGLETON : clusterPolicy;
        }

        private ScheduledTaskMisfirePolicy defaultMisfirePolicy() {
            return misfirePolicy == null ? ScheduledTaskMisfirePolicy.FIRE_ONCE : misfirePolicy;
        }

        private int defaultMaxAttempts() {
            if (maxAttempts == null) {
                return 3;
            }
            if (maxAttempts < 1) {
                throw new IllegalArgumentException("maxAttempts must be at least 1");
            }
            return maxAttempts;
        }

        private Duration timeout() {
            if (timeoutSeconds == null) {
                return Duration.ofMinutes(10);
            }
            if (timeoutSeconds < 1) {
                throw new IllegalArgumentException("timeoutSeconds must be positive");
            }
            return Duration.ofSeconds(timeoutSeconds);
        }
    }

    private record ScheduledTaskDefinitionResponse(
            Long id,
            @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"})
            MetadataScope metadataScope,
            Long appId,
            long versionNo,
            String definitionCode,
            String definitionName,
            String taskKind,
            ScheduledTaskExecutionMode defaultExecutionMode,
            boolean allowTenantSchedule,
            boolean enabled,
            Instant updatedAt
    ) {

        private static ScheduledTaskDefinitionResponse from(ScheduledTaskDefinition definition) {
            return new ScheduledTaskDefinitionResponse(
                    definition.id(),
                    definition.metadataScope(),
                    definition.appId(),
                    definition.versionNo(),
                    definition.taskCode(),
                    definition.taskName(),
                    toTaskKind(definition.taskSource()),
                    definition.defaultExecutionMode(),
                    definition.allowTenantSchedule(),
                    definition.status() == ScheduledTaskDefinitionStatus.ACTIVE,
                    definition.updatedAt()
            );
        }
    }

    private record ScheduledTaskScheduleResponse(
            Long id,
            ExecutionScope executionScope,
            @JsonInclude(JsonInclude.Include.ALWAYS) Long sourceAppId,
            Long definitionId,
            String scheduleCode,
            String scheduleName,
            ScheduledTaskSchedulerType schedulerType,
            ScheduledTaskExecutionMode executionMode,
            String taskKind,
            ScheduledTaskTriggerType triggerType,
            String cronExpression,
            Long fixedDelaySeconds,
            Long fixedRateSeconds,
            String timezone,
            ScheduledTaskClusterPolicy clusterPolicy,
            ScheduledTaskScheduleStatus status,
            Long httpEndpointProfileId,
            Map<String, Object> parameters,
            Instant nextTriggerAt,
            Instant updatedAt,
            String externalSchedulerJobId,
            ScheduledTaskExternalSyncStatus externalSchedulerSyncStatus,
            Instant externalSchedulerSyncedAt,
            String externalSchedulerError
    ) {

        private static ScheduledTaskScheduleResponse from(ScheduledTaskSchedule schedule) {
            Long fixedSeconds = schedule.fixedDelay() == null ? null : schedule.fixedDelay().toSeconds();
            return new ScheduledTaskScheduleResponse(
                    schedule.id(),
                    schedule.executionScope(),
                    schedule.sourceAppId(),
                    schedule.definitionId(),
                    schedule.scheduleCode(),
                    schedule.scheduleName(),
                    schedule.schedulerType(),
                    schedule.executionMode(),
                    toTaskKind(schedule.payload().containsKey("profileId") ? ScheduledTaskSource.HTTP_ENDPOINT : ScheduledTaskSource.CODE_REGISTERED),
                    schedule.triggerType(),
                    schedule.cronExpression(),
                    schedule.scheduleType() == ScheduledTaskScheduleType.FIXED_DELAY ? fixedSeconds : null,
                    schedule.scheduleType() == ScheduledTaskScheduleType.FIXED_RATE ? fixedSeconds : null,
                    schedule.timezone(),
                    schedule.clusterPolicy(),
                    schedule.status(),
                    optionalLong(schedule.payload().get("profileId")),
                    schedule.payload(),
                    schedule.nextTriggerAt(),
                    schedule.updatedAt(),
                    schedule.externalSchedulerJobId(),
                    schedule.externalSchedulerSyncStatus(),
                    schedule.externalSchedulerSyncedAt(),
                    schedule.externalSchedulerError()
            );
        }
    }

    private record ScheduledTaskTriggerRecordResponse(
            Long id,
            ExecutionScope executionScope,
            @JsonInclude(JsonInclude.Include.ALWAYS) Long sourceAppId,
            Long scheduleId,
            Long definitionId,
            ScheduledTaskTriggerType triggerType,
            ScheduledTaskTriggerStatus status,
            ScheduledTaskExecutionMode executionMode,
            Long asyncJobId,
            String nodeId,
            String fireInstanceKey,
            Instant startedAt,
            Instant finishedAt,
            Long durationMs,
            Map<String, Object> resultSummary,
            String message
    ) {

        private static ScheduledTaskTriggerRecordResponse from(ScheduledTaskTriggerRecord record) {
            return new ScheduledTaskTriggerRecordResponse(
                    record.id(),
                    record.executionScope(),
                    record.sourceAppId(),
                    record.scheduleId(),
                    record.definitionId(),
                    record.triggerType(),
                    record.status(),
                    record.executionMode(),
                    record.asyncJobId(),
                    record.nodeId(),
                    record.fireInstanceKey(),
                    record.actualFireAt(),
                    record.finishedAt(),
                    durationMillis(record),
                    record.resultSummary(),
                    toTriggerMessage(record)
            );
        }
    }

    private static String toTaskKind(ScheduledTaskSource source) {
        return source == ScheduledTaskSource.HTTP_ENDPOINT ? "HTTP_CALLBACK" : "CODE";
    }

    private static Long durationMillis(ScheduledTaskTriggerRecord record) {
        if (record.finishedAt() == null) {
            return null;
        }
        return Duration.between(record.actualFireAt(), record.finishedAt()).toMillis();
    }

    private static String toTriggerMessage(ScheduledTaskTriggerRecord record) {
        if (record.errorMessage() != null && !record.errorMessage().isBlank()) {
            return record.errorMessage();
        }
        if (record.errorCode() != null && !record.errorCode().isBlank()) {
            return record.errorCode();
        }
        Object reason = record.resultSummary().get("reason");
        if (reason != null) {
            return reason.toString();
        }
        return null;
    }

    private static Long optionalLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Long.valueOf(text);
        }
        return null;
    }

    private static String optionalText(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }
}
