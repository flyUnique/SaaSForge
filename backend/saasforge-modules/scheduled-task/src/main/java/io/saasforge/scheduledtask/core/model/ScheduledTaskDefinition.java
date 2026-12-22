package io.saasforge.scheduledtask.core.model;

import io.saasforge.metadata.MetadataScope;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public final class ScheduledTaskDefinition {

    private final Long id;
    private Long appId;
    private MetadataScope metadataScope;
    private ScheduledTaskDefinitionActor createdBy;
    private ScheduledTaskDefinitionActor updatedBy;
    private final String taskCode;
    private final String taskName;
    private final ScheduledTaskSource taskSource;
    private final String handlerKey;
    private final ScheduledTaskExecutionMode defaultExecutionMode;
    private final ScheduledTaskScheduleType defaultScheduleType;
    private final String defaultCronExpression;
    private final Duration defaultFixedDelay;
    private final String defaultTimezone;
    private final Map<String, Object> paramSchema;
    private final Map<String, Object> defaultPayload;
    private final boolean allowTenantSchedule;
    private ScheduledTaskDefinitionStatus status;
    private final Instant createdAt;
    private Instant updatedAt;
    private long versionNo;

    private ScheduledTaskDefinition(
            Long id,
            MetadataScope scope,
            Long appId,
            ScheduledTaskDefinitionDescriptor descriptor,
            ScheduledTaskDefinitionStatus status,
            Instant createdAt,
            Instant updatedAt,
            long versionNo
    ) {
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.appId = appId;
        this.metadataScope = scope;
        validateScope(this.metadataScope, appId);
        this.createdBy = ScheduledTaskDefinitionActor.system("code-definition-bootstrap");
        this.updatedBy = createdBy;
        Objects.requireNonNull(descriptor, "descriptor must not be null");
        this.taskCode = descriptor.taskCode();
        this.taskName = descriptor.taskName();
        this.taskSource = descriptor.taskSource();
        this.handlerKey = descriptor.handlerKey();
        this.defaultExecutionMode = descriptor.defaultExecutionMode();
        this.defaultScheduleType = descriptor.defaultScheduleType();
        this.defaultCronExpression = descriptor.defaultCronExpression();
        this.defaultFixedDelay = descriptor.defaultFixedDelay();
        this.defaultTimezone = descriptor.defaultTimezone();
        this.paramSchema = Map.copyOf(descriptor.paramSchema());
        this.defaultPayload = Map.copyOf(descriptor.defaultPayload());
        this.allowTenantSchedule = descriptor.allowTenantSchedule();
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        this.versionNo = versionNo;
    }

    public static ScheduledTaskDefinition create(
            Long id,
            Long appId,
            ScheduledTaskDefinitionDescriptor descriptor,
            Instant now
    ) {
        Objects.requireNonNull(appId, "appId must not be null for APP definition");
        return new ScheduledTaskDefinition(
                id,
                MetadataScope.APP,
                appId,
                descriptor,
                ScheduledTaskDefinitionStatus.ACTIVE,
                now,
                now,
                0
        );
    }

    public static ScheduledTaskDefinition createGlobal(Long id, ScheduledTaskDefinitionDescriptor descriptor, Instant now) {
        return new ScheduledTaskDefinition(id, MetadataScope.GLOBAL, null, descriptor, ScheduledTaskDefinitionStatus.ACTIVE, now, now, 0);
    }

    public static ScheduledTaskDefinition rehydrate(
            Long id, MetadataScope scope, Long appId, ScheduledTaskDefinitionDescriptor descriptor,
            ScheduledTaskDefinitionStatus status, Instant createdAt, Instant updatedAt, long versionNo,
            ScheduledTaskDefinitionActor createdBy, ScheduledTaskDefinitionActor updatedBy
    ) {
        validateScope(scope, appId);
        ScheduledTaskDefinition definition = new ScheduledTaskDefinition(id, scope, appId, descriptor, status, createdAt, updatedAt, versionNo);
        definition.createdBy = Objects.requireNonNull(createdBy, "createdBy must not be null");
        definition.updatedBy = Objects.requireNonNull(updatedBy, "updatedBy must not be null");
        return definition;
    }

    public void changeScope(MetadataScope scope, Long appId, ScheduledTaskDefinitionActor actor, Instant now) {
        validateScope(scope, appId);
        this.metadataScope = scope;
        this.appId = appId;
        this.updatedBy = Objects.requireNonNull(actor, "actor must not be null");
        touch(now);
    }

    private static void validateScope(MetadataScope scope, Long appId) {
        new io.saasforge.metadata.MetadataOwner(scope, appId, null)
                .requireSupported(java.util.Set.of(MetadataScope.GLOBAL, MetadataScope.APP));
    }

    public boolean isVisibleTo(Long sourceAppId) {
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        return metadataScope == MetadataScope.GLOBAL || sourceAppId.equals(appId);
    }

    public MetadataScope metadataScope() { return metadataScope; }
    public ScheduledTaskDefinitionActor createdBy() { return createdBy; }
    public ScheduledTaskDefinitionActor updatedBy() { return updatedBy; }

    public void activate(ScheduledTaskDefinitionActor actor, Instant now) {
        updatedBy = Objects.requireNonNull(actor, "actor must not be null");
        activate(now);
    }

    public void disable(ScheduledTaskDefinitionActor actor, Instant now) {
        updatedBy = Objects.requireNonNull(actor, "actor must not be null");
        disable(now);
    }

    private void activate(Instant now) {
        status = ScheduledTaskDefinitionStatus.ACTIVE;
        touch(now);
    }

    private void disable(Instant now) {
        status = ScheduledTaskDefinitionStatus.DISABLED;
        touch(now);
    }

    private void touch(Instant now) {
        updatedAt = Objects.requireNonNull(now, "now must not be null");
        versionNo += 1;
    }

    public ScheduledTaskDefinitionDescriptor descriptor() {
        return new ScheduledTaskDefinitionDescriptor(taskCode, taskName, taskSource, handlerKey,
                defaultExecutionMode, defaultScheduleType, defaultCronExpression, defaultFixedDelay,
                defaultTimezone, paramSchema, defaultPayload, allowTenantSchedule);
    }

    public ScheduledTaskDefinition refreshDescriptor(ScheduledTaskDefinitionDescriptor descriptor, Instant now) {
        return rehydrate(id, metadataScope, appId, descriptor, status, createdAt,
                Objects.requireNonNull(now, "now must not be null"), versionNo + 1,
                createdBy, ScheduledTaskDefinitionActor.system("code-definition-bootstrap"));
    }

    public Long id() {
        return id;
    }

    public Long appId() {
        return appId;
    }

    public String taskCode() {
        return taskCode;
    }

    public String taskName() {
        return taskName;
    }

    public ScheduledTaskSource taskSource() {
        return taskSource;
    }

    public String handlerKey() {
        return handlerKey;
    }

    public ScheduledTaskExecutionMode defaultExecutionMode() {
        return defaultExecutionMode;
    }

    public ScheduledTaskScheduleType defaultScheduleType() {
        return defaultScheduleType;
    }

    public String defaultCronExpression() {
        return defaultCronExpression;
    }

    public Duration defaultFixedDelay() {
        return defaultFixedDelay;
    }

    public String defaultTimezone() {
        return defaultTimezone;
    }

    public Map<String, Object> paramSchema() {
        return paramSchema;
    }

    public Map<String, Object> defaultPayload() {
        return defaultPayload;
    }

    public boolean allowTenantSchedule() {
        return allowTenantSchedule;
    }

    public ScheduledTaskDefinitionStatus status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long versionNo() {
        return versionNo;
    }
}
