package io.saasforge.audit.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "audit_log", autoResultMap = true)
public class AuditLogEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("execution_scope")
    private String executionScope;

    @TableField("source_app_id")
    private Long sourceAppId;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("event_id")
    private String eventId;

    @TableField("event_type")
    private String eventType;

    @TableField("schema_version")
    private Integer schemaVersion;

    @TableField("actor_type")
    private String actorType;

    @TableField("actor_id")
    private Long actorId;

    @TableField("actor_name")
    private String actorName;
    private String executionReference;

    @TableField("action")
    private String action;

    @TableField("resource_type")
    private String resourceType;

    @TableField("resource_id")
    private String resourceId;

    @TableField("resource_code")
    private String resourceCode;

    @TableField("outcome")
    private String outcome;

    @TableField("failure_reason")
    private String failureReason;

    @TableField("occurred_at")
    private Instant occurredAt;

    @TableField("trace_id")
    private String traceId;

    @TableField("client_ip")
    private String clientIp;

    @TableField("user_agent")
    private String userAgent;

    @TableField("payload_sensitivity")
    private String payloadSensitivity;

    @TableField("payload_persistence_policy")
    private String payloadPersistencePolicy;

    @TableField("retention_class")
    private String retentionClass;

    @TableField("retention_until")
    private Instant retentionUntil;

    @TableField("payload_redacted_at")
    private Instant payloadRedactedAt;

    @TableField(value = "payload", typeHandler = JsonbStringTypeHandler.class)
    private String payload;

    @TableField("created_at")
    private Instant createdAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getExecutionScope() { return executionScope; }

    public void setExecutionScope(String executionScope) { this.executionScope = executionScope; }

    public Long getSourceAppId() {
        return sourceAppId;
    }

    public void setSourceAppId(Long sourceAppId) {
        this.sourceAppId = sourceAppId;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public Integer getSchemaVersion() {
        return schemaVersion;
    }

    public void setSchemaVersion(Integer schemaVersion) {
        this.schemaVersion = schemaVersion;
    }

    public String getActorType() {
        return actorType;
    }

    public void setActorType(String actorType) {
        this.actorType = actorType;
    }

    public Long getActorId() {
        return actorId;
    }

    public void setActorId(Long actorId) {
        this.actorId = actorId;
    }

    public String getExecutionReference() { return executionReference; }
    public void setExecutionReference(String executionReference) { this.executionReference = executionReference; }

    public String getActorName() {
        return actorName;
    }

    public void setActorName(String actorName) {
        this.actorName = actorName;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getResourceType() {
        return resourceType;
    }

    public void setResourceType(String resourceType) {
        this.resourceType = resourceType;
    }

    public String getResourceId() {
        return resourceId;
    }

    public void setResourceId(String resourceId) {
        this.resourceId = resourceId;
    }

    public String getResourceCode() {
        return resourceCode;
    }

    public void setResourceCode(String resourceCode) {
        this.resourceCode = resourceCode;
    }

    public String getOutcome() {
        return outcome;
    }

    public void setOutcome(String outcome) {
        this.outcome = outcome;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public void setFailureReason(String failureReason) {
        this.failureReason = failureReason;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(Instant occurredAt) {
        this.occurredAt = occurredAt;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public String getClientIp() {
        return clientIp;
    }

    public void setClientIp(String clientIp) {
        this.clientIp = clientIp;
    }

    public String getUserAgent() {
        return userAgent;
    }

    public void setUserAgent(String userAgent) {
        this.userAgent = userAgent;
    }

    public String getPayloadSensitivity() {
        return payloadSensitivity;
    }

    public void setPayloadSensitivity(String payloadSensitivity) {
        this.payloadSensitivity = payloadSensitivity;
    }

    public String getPayloadPersistencePolicy() {
        return payloadPersistencePolicy;
    }

    public void setPayloadPersistencePolicy(String payloadPersistencePolicy) {
        this.payloadPersistencePolicy = payloadPersistencePolicy;
    }

    public String getRetentionClass() {
        return retentionClass;
    }

    public void setRetentionClass(String retentionClass) {
        this.retentionClass = retentionClass;
    }

    public Instant getRetentionUntil() {
        return retentionUntil;
    }

    public void setRetentionUntil(Instant retentionUntil) {
        this.retentionUntil = retentionUntil;
    }

    public Instant getPayloadRedactedAt() {
        return payloadRedactedAt;
    }

    public void setPayloadRedactedAt(Instant payloadRedactedAt) {
        this.payloadRedactedAt = payloadRedactedAt;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
