package io.saasforge.iam.adapter.persistence.mybatis.directory;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.Instant;

@TableName("iam_user_directory_sync_run")
public class DirectorySyncRunEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField("source_code")
    private String sourceCode;
    @TableField("enterprise_namespace")
    private String enterpriseNamespace;
    @TableField("source_app_id")
    private Long sourceAppId;
    @TableField("tenant_id")
    private Long tenantId;
    @TableField("request_key")
    private String requestKey;
    @TableField("job_id")
    private Long jobId;
    @TableField("requested_by_type")
    private String requestedByType;
    @TableField("requested_by_id")
    private Long requestedById;
    @TableField("requested_execution_reference")
    private String requestedExecutionReference;
    @TableField("requested_at")
    private Instant requestedAt;
    @TableField("execution_reference")
    private String executionReference;
    @TableField("status")
    private String status;
    @TableField("attempt")
    private Integer attempt;
    @TableField("source_total")
    private Long sourceTotal;
    @TableField("scan_complete")
    private Boolean scanComplete;
    @TableField("processed_count")
    private Long processedCount;
    @TableField("created_count")
    private Long createdCount;
    @TableField("updated_count")
    private Long updatedCount;
    @TableField("unchanged_count")
    private Long unchangedCount;
    @TableField("departed_count")
    private Long departedCount;
    @TableField("conflict_count")
    private Long conflictCount;
    @TableField("failed_count")
    private Long failedCount;
    @TableField("started_at")
    private Instant startedAt;
    @TableField("completed_at")
    private Instant completedAt;
    @TableField("lease_expires_at")
    private Instant leaseExpiresAt;
    @TableField("fence_no")
    private Long fenceNo;
    @TableField("last_error_code")
    private String lastErrorCode;
    @TableField("version_no")
    private Long versionNo;
    public Long getId() { return id; }
    public void setId(Long value) { this.id = value; }
    public String getSourceCode() { return sourceCode; }
    public void setSourceCode(String value) { this.sourceCode = value; }
    public String getEnterpriseNamespace() { return enterpriseNamespace; }
    public void setEnterpriseNamespace(String value) { this.enterpriseNamespace = value; }
    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long value) { this.sourceAppId = value; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long value) { this.tenantId = value; }
    public String getRequestKey() { return requestKey; }
    public void setRequestKey(String value) { this.requestKey = value; }
    public Long getJobId() { return jobId; }
    public void setJobId(Long value) { this.jobId = value; }
    public String getRequestedByType() { return requestedByType; }
    public void setRequestedByType(String value) { this.requestedByType = value; }
    public Long getRequestedById() { return requestedById; }
    public void setRequestedById(Long value) { this.requestedById = value; }
    public String getRequestedExecutionReference() { return requestedExecutionReference; }
    public void setRequestedExecutionReference(String value) { this.requestedExecutionReference = value; }
    public Instant getRequestedAt() { return requestedAt; }
    public void setRequestedAt(Instant value) { this.requestedAt = value; }
    public String getExecutionReference() { return executionReference; }
    public void setExecutionReference(String value) { this.executionReference = value; }
    public String getStatus() { return status; }
    public void setStatus(String value) { this.status = value; }
    public Integer getAttempt() { return attempt; }
    public void setAttempt(Integer value) { this.attempt = value; }
    public Long getSourceTotal() { return sourceTotal; }
    public void setSourceTotal(Long value) { this.sourceTotal = value; }
    public Boolean getScanComplete() { return scanComplete; }
    public void setScanComplete(Boolean value) { this.scanComplete = value; }
    public Long getProcessedCount() { return processedCount; }
    public void setProcessedCount(Long value) { this.processedCount = value; }
    public Long getCreatedCount() { return createdCount; }
    public void setCreatedCount(Long value) { this.createdCount = value; }
    public Long getUpdatedCount() { return updatedCount; }
    public void setUpdatedCount(Long value) { this.updatedCount = value; }
    public Long getUnchangedCount() { return unchangedCount; }
    public void setUnchangedCount(Long value) { this.unchangedCount = value; }
    public Long getDepartedCount() { return departedCount; }
    public void setDepartedCount(Long value) { this.departedCount = value; }
    public Long getConflictCount() { return conflictCount; }
    public void setConflictCount(Long value) { this.conflictCount = value; }
    public Long getFailedCount() { return failedCount; }
    public void setFailedCount(Long value) { this.failedCount = value; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant value) { this.startedAt = value; }
    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant value) { this.completedAt = value; }
    public Instant getLeaseExpiresAt() { return leaseExpiresAt; }
    public void setLeaseExpiresAt(Instant value) { this.leaseExpiresAt = value; }
    public Long getFenceNo() { return fenceNo; }
    public void setFenceNo(Long value) { this.fenceNo = value; }
    public String getLastErrorCode() { return lastErrorCode; }
    public void setLastErrorCode(String value) { this.lastErrorCode = value; }
    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long value) { this.versionNo = value; }
}
