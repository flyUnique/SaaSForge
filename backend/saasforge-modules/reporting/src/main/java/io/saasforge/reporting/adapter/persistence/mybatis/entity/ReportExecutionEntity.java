package io.saasforge.reporting.adapter.persistence.mybatis.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("report_execution")
public class ReportExecutionEntity {
    private Long routeBindingId;
    public Long getRouteBindingId() { return routeBindingId; }
    public void setRouteBindingId(Long value) { routeBindingId=value; }

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long sourceAppId;
    private Long tenantId;
    private Long reportDefinitionId;
    private Long reportVersionId;
    private Long requestedBy;
    private Long executionPrincipalId;
    private Long asyncJobId;
    private String idempotencyKey;
    private String triggerType;
    private String parameterJson;
    private String parameterDigest;
    private String dataScopeDigest;
    private String securityContextDigest;
    private String compiledPlanDigest;
    private String status;
    private Instant startedAt;
    private Instant finishedAt;
    private String errorCode;
    private String errorMessage;
    private Instant createdAt;
    private Instant updatedAt;
    private Long versionNo;
    @TableField(exist = false)
    private Long snapshotId;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long sourceAppId) { this.sourceAppId = sourceAppId; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public Long getReportDefinitionId() { return reportDefinitionId; }
    public void setReportDefinitionId(Long reportDefinitionId) { this.reportDefinitionId = reportDefinitionId; }
    public Long getReportVersionId() { return reportVersionId; }
    public void setReportVersionId(Long reportVersionId) { this.reportVersionId = reportVersionId; }
    public Long getRequestedBy() { return requestedBy; }
    public void setRequestedBy(Long requestedBy) { this.requestedBy = requestedBy; }
    public Long getExecutionPrincipalId() { return executionPrincipalId; }
    public void setExecutionPrincipalId(Long executionPrincipalId) { this.executionPrincipalId = executionPrincipalId; }
    public Long getAsyncJobId() { return asyncJobId; }
    public void setAsyncJobId(Long asyncJobId) { this.asyncJobId = asyncJobId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public String getTriggerType() { return triggerType; }
    public void setTriggerType(String triggerType) { this.triggerType = triggerType; }
    public String getParameterJson() { return parameterJson; }
    public void setParameterJson(String parameterJson) { this.parameterJson = parameterJson; }
    public String getParameterDigest() { return parameterDigest; }
    public void setParameterDigest(String parameterDigest) { this.parameterDigest = parameterDigest; }
    public String getDataScopeDigest() { return dataScopeDigest; }
    public void setDataScopeDigest(String dataScopeDigest) { this.dataScopeDigest = dataScopeDigest; }
    public String getSecurityContextDigest() { return securityContextDigest; }
    public void setSecurityContextDigest(String securityContextDigest) { this.securityContextDigest = securityContextDigest; }
    public String getCompiledPlanDigest() { return compiledPlanDigest; }
    public void setCompiledPlanDigest(String compiledPlanDigest) { this.compiledPlanDigest = compiledPlanDigest; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) { this.finishedAt = finishedAt; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long versionNo) { this.versionNo = versionNo; }
    public Long getSnapshotId() { return snapshotId; }
    public void setSnapshotId(Long snapshotId) { this.snapshotId = snapshotId; }
}
