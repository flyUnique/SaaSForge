package io.saasforge.asynctask.adapter.persistence.mybatis.job;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "async_job", autoResultMap = true)
public class AsyncJobEntity {

    @TableId(value = "job_id", type = IdType.ASSIGN_ID)
    private Long jobId;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField(value = "source_app_id", insertStrategy = FieldStrategy.ALWAYS, updateStrategy = FieldStrategy.ALWAYS)
    private Long sourceAppId;

    @TableField("execution_scope")
    private String executionScope;

    @TableField("requested_by_type")
    private String requestedByType;

    @TableField(value = "requested_by_id", insertStrategy = FieldStrategy.ALWAYS, updateStrategy = FieldStrategy.ALWAYS)
    private Long requestedById;

    @TableField("job_type")
    private String jobType;

    @TableField("biz_type")
    private String bizType;

    @TableField("biz_id")
    private String bizId;

    @TableField(value = "idempotency_key", updateStrategy = FieldStrategy.ALWAYS)
    private String idempotencyKey;

    @TableField("trigger_mode")
    private String triggerMode;

    @TableField(value = "trigger_reference", insertStrategy = FieldStrategy.ALWAYS, updateStrategy = FieldStrategy.ALWAYS)
    private String triggerReference;

    public String getTriggerReference() { return triggerReference; }
    public void setTriggerReference(String value) { triggerReference=value; }

    @TableField("priority")
    private int priority;

    @TableField("status")
    private String status;

    @TableField(value = "payload", typeHandler = JsonbStringTypeHandler.class)
    private String payload;

    @TableField(value = "result_payload", typeHandler = JsonbStringTypeHandler.class)
    private String resultPayload;

    @TableField(value = "steps_payload", typeHandler = JsonbStringTypeHandler.class)
    private String stepsPayload;

    @TableField("max_attempts")
    private int maxAttempts;

    @TableField("attempts")
    private int attempts;
    @TableField("retry_on_timeout")
    private boolean retryOnTimeout;

    @TableField("retry_baseline_attempt")
    private int retryBaselineAttempt;

    @TableField("queued_timeout_count")
    private int queuedTimeoutCount;

    @TableField("progress_percent")
    private int progressPercent;

    @TableField(value = "progress_description", updateStrategy = FieldStrategy.ALWAYS)
    private String progressDescription;

    @TableField(value = "last_error", updateStrategy = FieldStrategy.ALWAYS)
    private String lastError;

    @TableField("next_run_at")
    private Instant nextRunAt;

    @TableField(value = "timeout_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant timeoutAt;

    @TableField(value = "started_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant startedAt;

    @TableField(value = "finished_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant finishedAt;

    @TableField(value = "cancellation_requested_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant cancellationRequestedAt;

    @TableField(value = "trace_id", updateStrategy = FieldStrategy.ALWAYS)
    private String traceId;

    @TableField("version_no")
    private long versionNo;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;

    public Long getJobId() {
        return jobId;
    }

    public void setJobId(Long jobId) {
        this.jobId = jobId;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getSourceAppId() {
        return sourceAppId;
    }

    public void setSourceAppId(Long sourceAppId) {
        this.sourceAppId = sourceAppId;
    }

    public String getExecutionScope() {
        return executionScope;
    }

    public void setExecutionScope(String executionScope) {
        this.executionScope = executionScope;
    }

    public String getRequestedByType() {
        return requestedByType;
    }

    public void setRequestedByType(String requestedByType) {
        this.requestedByType = requestedByType;
    }

    public Long getRequestedById() {
        return requestedById;
    }

    public void setRequestedById(Long requestedById) {
        this.requestedById = requestedById;
    }

    public String getJobType() {
        return jobType;
    }

    public void setJobType(String jobType) {
        this.jobType = jobType;
    }

    public String getBizType() {
        return bizType;
    }

    public void setBizType(String bizType) {
        this.bizType = bizType;
    }

    public String getBizId() {
        return bizId;
    }

    public void setBizId(String bizId) {
        this.bizId = bizId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getTriggerMode() {
        return triggerMode;
    }

    public void setTriggerMode(String triggerMode) {
        this.triggerMode = triggerMode;
    }

    public int getPriority() {
        return priority;
    }

    public void setPriority(int priority) {
        this.priority = priority;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }

    public String getResultPayload() {
        return resultPayload;
    }

    public void setResultPayload(String resultPayload) {
        this.resultPayload = resultPayload;
    }

    public String getStepsPayload() {
        return stepsPayload;
    }

    public void setStepsPayload(String stepsPayload) {
        this.stepsPayload = stepsPayload;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public boolean isRetryOnTimeout() { return retryOnTimeout; }
    public void setRetryOnTimeout(boolean retryOnTimeout) { this.retryOnTimeout = retryOnTimeout; }
    public int getRetryBaselineAttempt() { return retryBaselineAttempt; }
    public void setRetryBaselineAttempt(int retryBaselineAttempt) { this.retryBaselineAttempt = retryBaselineAttempt; }
    public int getQueuedTimeoutCount() { return queuedTimeoutCount; }
    public void setQueuedTimeoutCount(int queuedTimeoutCount) { this.queuedTimeoutCount = queuedTimeoutCount; }

    public int getAttempts() {
        return attempts;
    }

    public void setAttempts(int attempts) {
        this.attempts = attempts;
    }

    public int getProgressPercent() {
        return progressPercent;
    }

    public void setProgressPercent(int progressPercent) {
        this.progressPercent = progressPercent;
    }

    public String getProgressDescription() {
        return progressDescription;
    }

    public void setProgressDescription(String progressDescription) {
        this.progressDescription = progressDescription;
    }

    public String getLastError() {
        return lastError;
    }

    public void setLastError(String lastError) {
        this.lastError = lastError;
    }

    public Instant getNextRunAt() {
        return nextRunAt;
    }

    public void setNextRunAt(Instant nextRunAt) {
        this.nextRunAt = nextRunAt;
    }

    public Instant getTimeoutAt() {
        return timeoutAt;
    }

    public void setTimeoutAt(Instant timeoutAt) {
        this.timeoutAt = timeoutAt;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }

    public Instant getCancellationRequestedAt() {
        return cancellationRequestedAt;
    }

    public void setCancellationRequestedAt(Instant cancellationRequestedAt) {
        this.cancellationRequestedAt = cancellationRequestedAt;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public long getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(long versionNo) {
        this.versionNo = versionNo;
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
}
