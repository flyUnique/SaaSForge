package io.saasforge.scheduledtask.adapter.persistence.mybatis.schedule;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "scheduled_task_schedule", autoResultMap = true)
public class ScheduledTaskScheduleEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField("tenant_id")
    private Long tenantId;
    @TableField(value = "source_app_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long sourceAppId;
    @TableField("execution_scope")
    private String executionScope;
    @TableField("definition_id")
    private Long definitionId;
    @TableField("schedule_code")
    private String scheduleCode;
    @TableField("schedule_name")
    private String scheduleName;
    @TableField("scheduler_type")
    private String schedulerType;
    @TableField("execution_mode")
    private String executionMode;
    @TableField("schedule_type")
    private String scheduleType;
    @TableField("cron_expression")
    private String cronExpression;
    @TableField("fixed_delay_seconds")
    private Integer fixedDelaySeconds;
    @TableField("timezone")
    private String timezone;
    @TableField(value = "payload", typeHandler = JsonbStringTypeHandler.class)
    private String payload;
    @TableField("cluster_policy")
    private String clusterPolicy;
    @TableField("concurrency_policy")
    private String concurrencyPolicy;
    @TableField("misfire_policy")
    private String misfirePolicy;
    @TableField("max_attempts")
    private int maxAttempts;
    @TableField("timeout_seconds")
    private Integer timeoutSeconds;
    @TableField("status")
    private String status;
    @TableField("next_trigger_at")
    private Instant nextTriggerAt;
    @TableField("last_trigger_at")
    private Instant lastTriggerAt;
    @TableField("external_scheduler_job_id")
    private String externalSchedulerJobId;
    @TableField("external_scheduler_sync_status")
    private String externalSchedulerSyncStatus;
    @TableField("external_scheduler_synced_at")
    private Instant externalSchedulerSyncedAt;
    @TableField("external_scheduler_error")
    private String externalSchedulerError;
    @TableField("created_at")
    private Instant createdAt;
    @TableField("updated_at")
    private Instant updatedAt;
    @TableField("version_no")
    private long versionNo;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public String getExecutionScope() {
        return executionScope;
    }

    public void setExecutionScope(String executionScope) {
        this.executionScope = executionScope;
    }

    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long sourceAppId) { this.sourceAppId = sourceAppId; }
    public Long getDefinitionId() { return definitionId; }
    public void setDefinitionId(Long definitionId) { this.definitionId = definitionId; }
    public String getScheduleCode() { return scheduleCode; }
    public void setScheduleCode(String scheduleCode) { this.scheduleCode = scheduleCode; }
    public String getScheduleName() { return scheduleName; }
    public void setScheduleName(String scheduleName) { this.scheduleName = scheduleName; }
    public String getSchedulerType() { return schedulerType; }
    public void setSchedulerType(String schedulerType) { this.schedulerType = schedulerType; }
    public String getExecutionMode() { return executionMode; }
    public void setExecutionMode(String executionMode) { this.executionMode = executionMode; }
    public String getScheduleType() { return scheduleType; }
    public void setScheduleType(String scheduleType) { this.scheduleType = scheduleType; }
    public String getCronExpression() { return cronExpression; }
    public void setCronExpression(String cronExpression) { this.cronExpression = cronExpression; }
    public Integer getFixedDelaySeconds() { return fixedDelaySeconds; }
    public void setFixedDelaySeconds(Integer fixedDelaySeconds) { this.fixedDelaySeconds = fixedDelaySeconds; }
    public String getTimezone() { return timezone; }
    public void setTimezone(String timezone) { this.timezone = timezone; }
    public String getPayload() { return payload; }
    public void setPayload(String payload) { this.payload = payload; }
    public String getClusterPolicy() { return clusterPolicy; }
    public void setClusterPolicy(String clusterPolicy) { this.clusterPolicy = clusterPolicy; }
    public String getConcurrencyPolicy() { return concurrencyPolicy; }
    public void setConcurrencyPolicy(String concurrencyPolicy) { this.concurrencyPolicy = concurrencyPolicy; }
    public String getMisfirePolicy() { return misfirePolicy; }
    public void setMisfirePolicy(String misfirePolicy) { this.misfirePolicy = misfirePolicy; }
    public int getMaxAttempts() { return maxAttempts; }
    public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
    public Integer getTimeoutSeconds() { return timeoutSeconds; }
    public void setTimeoutSeconds(Integer timeoutSeconds) { this.timeoutSeconds = timeoutSeconds; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Instant getNextTriggerAt() { return nextTriggerAt; }
    public void setNextTriggerAt(Instant nextTriggerAt) { this.nextTriggerAt = nextTriggerAt; }
    public Instant getLastTriggerAt() { return lastTriggerAt; }
    public void setLastTriggerAt(Instant lastTriggerAt) { this.lastTriggerAt = lastTriggerAt; }
    public String getExternalSchedulerJobId() { return externalSchedulerJobId; }
    public void setExternalSchedulerJobId(String externalSchedulerJobId) { this.externalSchedulerJobId = externalSchedulerJobId; }
    public String getExternalSchedulerSyncStatus() { return externalSchedulerSyncStatus; }
    public void setExternalSchedulerSyncStatus(String externalSchedulerSyncStatus) { this.externalSchedulerSyncStatus = externalSchedulerSyncStatus; }
    public Instant getExternalSchedulerSyncedAt() { return externalSchedulerSyncedAt; }
    public void setExternalSchedulerSyncedAt(Instant externalSchedulerSyncedAt) { this.externalSchedulerSyncedAt = externalSchedulerSyncedAt; }
    public String getExternalSchedulerError() { return externalSchedulerError; }
    public void setExternalSchedulerError(String externalSchedulerError) { this.externalSchedulerError = externalSchedulerError; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public long getVersionNo() { return versionNo; }
    public void setVersionNo(long versionNo) { this.versionNo = versionNo; }
}
