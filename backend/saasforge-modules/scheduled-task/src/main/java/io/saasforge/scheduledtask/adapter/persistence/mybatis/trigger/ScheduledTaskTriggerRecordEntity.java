package io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "scheduled_task_trigger_record", autoResultMap = true)
public class ScheduledTaskTriggerRecordEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField("tenant_id")
    private Long tenantId;
    @TableField(value = "source_app_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long sourceAppId;
    @TableField("execution_scope")
    private String executionScope;
    @TableField("schedule_id")
    private Long scheduleId;
    @TableField("definition_id")
    private Long definitionId;
    @TableField("scheduler_type")
    private String schedulerType;
    @TableField("execution_mode")
    private String executionMode;
    @TableField("trigger_type")
    private String triggerType;
    @TableField("scheduled_fire_at")
    private Instant scheduledFireAt;
    @TableField("actual_fire_at")
    private Instant actualFireAt;
    @TableField("node_id")
    private String nodeId;
    @TableField("fire_instance_key")
    private String fireInstanceKey;
    @TableField("trace_id")
    private String traceId;
    @TableField("status")
    private String status;
    @TableField("async_job_id")
    private Long asyncJobId;
    @TableField(value = "result_summary", typeHandler = JsonbStringTypeHandler.class)
    private String resultSummary;
    @TableField("error_code")
    private String errorCode;
    @TableField("error_message")
    private String errorMessage;
    @TableField("finished_at")
    private Instant finishedAt;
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
    public Long getScheduleId() { return scheduleId; }
    public void setScheduleId(Long scheduleId) { this.scheduleId = scheduleId; }
    public Long getDefinitionId() { return definitionId; }
    public void setDefinitionId(Long definitionId) { this.definitionId = definitionId; }
    public String getSchedulerType() { return schedulerType; }
    public void setSchedulerType(String schedulerType) { this.schedulerType = schedulerType; }
    public String getExecutionMode() { return executionMode; }
    public void setExecutionMode(String executionMode) { this.executionMode = executionMode; }
    public String getTriggerType() { return triggerType; }
    public void setTriggerType(String triggerType) { this.triggerType = triggerType; }
    public Instant getScheduledFireAt() { return scheduledFireAt; }
    public void setScheduledFireAt(Instant scheduledFireAt) { this.scheduledFireAt = scheduledFireAt; }
    public Instant getActualFireAt() { return actualFireAt; }
    public void setActualFireAt(Instant actualFireAt) { this.actualFireAt = actualFireAt; }
    public String getNodeId() { return nodeId; }
    public void setNodeId(String nodeId) { this.nodeId = nodeId; }
    public String getFireInstanceKey() { return fireInstanceKey; }
    public void setFireInstanceKey(String fireInstanceKey) { this.fireInstanceKey = fireInstanceKey; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Long getAsyncJobId() { return asyncJobId; }
    public void setAsyncJobId(Long asyncJobId) { this.asyncJobId = asyncJobId; }
    public String getResultSummary() { return resultSummary; }
    public void setResultSummary(String resultSummary) { this.resultSummary = resultSummary; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) { this.finishedAt = finishedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public long getVersionNo() { return versionNo; }
    public void setVersionNo(long versionNo) { this.versionNo = versionNo; }
}
