package io.saasforge.scheduledtask.adapter.persistence.mybatis.definition;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "scheduled_task_definition", autoResultMap = true)
public class ScheduledTaskDefinitionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField(value = "app_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long appId;

    @TableField("task_code")
    private String taskCode;

    @TableField("task_name")
    private String taskName;

    @TableField("task_source")
    private String taskSource;

    @TableField("handler_key")
    private String handlerKey;

    @TableField("default_execution_mode")
    private String defaultExecutionMode;

    @TableField("default_schedule_type")
    private String defaultScheduleType;

    @TableField("default_cron_expression")
    private String defaultCronExpression;

    @TableField("default_fixed_delay_seconds")
    private Integer defaultFixedDelaySeconds;

    @TableField("default_timezone")
    private String defaultTimezone;

    @TableField(value = "param_schema", typeHandler = JsonbStringTypeHandler.class)
    private String paramSchema;

    @TableField(value = "default_payload", typeHandler = JsonbStringTypeHandler.class)
    private String defaultPayload;

    @TableField("allow_tenant_schedule")
    private boolean allowTenantSchedule;

    @TableField("status")
    private String status;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;

    @TableField("version_no")
    private long versionNo;

    @TableField(value = "metadata_scope", updateStrategy = FieldStrategy.ALWAYS)
    private String metadataScope;

    @TableField(value = "created_by_type", updateStrategy = FieldStrategy.ALWAYS)
    private String createdByType;

    @TableField(value = "created_by_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long createdById;

    @TableField(value = "created_by_reference", updateStrategy = FieldStrategy.ALWAYS)
    private String createdByReference;

    @TableField(value = "updated_by_type", updateStrategy = FieldStrategy.ALWAYS)
    private String updatedByType;

    @TableField(value = "updated_by_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long updatedById;

    @TableField(value = "updated_by_reference", updateStrategy = FieldStrategy.ALWAYS)
    private String updatedByReference;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getAppId() {
        return appId;
    }

    public void setAppId(Long appId) {
        this.appId = appId;
    }

    public String getTaskCode() {
        return taskCode;
    }

    public void setTaskCode(String taskCode) {
        this.taskCode = taskCode;
    }

    public String getTaskName() {
        return taskName;
    }

    public void setTaskName(String taskName) {
        this.taskName = taskName;
    }

    public String getTaskSource() {
        return taskSource;
    }

    public void setTaskSource(String taskSource) {
        this.taskSource = taskSource;
    }

    public String getHandlerKey() {
        return handlerKey;
    }

    public void setHandlerKey(String handlerKey) {
        this.handlerKey = handlerKey;
    }

    public String getDefaultExecutionMode() {
        return defaultExecutionMode;
    }

    public void setDefaultExecutionMode(String defaultExecutionMode) {
        this.defaultExecutionMode = defaultExecutionMode;
    }

    public String getDefaultScheduleType() {
        return defaultScheduleType;
    }

    public void setDefaultScheduleType(String defaultScheduleType) {
        this.defaultScheduleType = defaultScheduleType;
    }

    public String getDefaultCronExpression() {
        return defaultCronExpression;
    }

    public void setDefaultCronExpression(String defaultCronExpression) {
        this.defaultCronExpression = defaultCronExpression;
    }

    public Integer getDefaultFixedDelaySeconds() {
        return defaultFixedDelaySeconds;
    }

    public void setDefaultFixedDelaySeconds(Integer defaultFixedDelaySeconds) {
        this.defaultFixedDelaySeconds = defaultFixedDelaySeconds;
    }

    public String getDefaultTimezone() {
        return defaultTimezone;
    }

    public void setDefaultTimezone(String defaultTimezone) {
        this.defaultTimezone = defaultTimezone;
    }

    public String getParamSchema() {
        return paramSchema;
    }

    public void setParamSchema(String paramSchema) {
        this.paramSchema = paramSchema;
    }

    public String getDefaultPayload() {
        return defaultPayload;
    }

    public void setDefaultPayload(String defaultPayload) {
        this.defaultPayload = defaultPayload;
    }

    public boolean isAllowTenantSchedule() {
        return allowTenantSchedule;
    }

    public void setAllowTenantSchedule(boolean allowTenantSchedule) {
        this.allowTenantSchedule = allowTenantSchedule;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public long getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(long versionNo) {
        this.versionNo = versionNo;
    }

    public String getMetadataScope() { return metadataScope; }

    public void setMetadataScope(String metadataScope) { this.metadataScope = metadataScope; }

    public String getCreatedByType() { return createdByType; }

    public void setCreatedByType(String createdByType) { this.createdByType = createdByType; }

    public Long getCreatedById() { return createdById; }

    public void setCreatedById(Long createdById) { this.createdById = createdById; }

    public String getCreatedByReference() { return createdByReference; }

    public void setCreatedByReference(String createdByReference) { this.createdByReference = createdByReference; }

    public String getUpdatedByType() { return updatedByType; }

    public void setUpdatedByType(String updatedByType) { this.updatedByType = updatedByType; }

    public Long getUpdatedById() { return updatedById; }

    public void setUpdatedById(Long updatedById) { this.updatedById = updatedById; }

    public String getUpdatedByReference() { return updatedByReference; }

    public void setUpdatedByReference(String updatedByReference) { this.updatedByReference = updatedByReference; }
}
