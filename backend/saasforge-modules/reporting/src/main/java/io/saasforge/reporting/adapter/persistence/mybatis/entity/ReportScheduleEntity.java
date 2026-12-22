package io.saasforge.reporting.adapter.persistence.mybatis.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("report_schedule")
public class ReportScheduleEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long tenantId;
    private Long sourceAppId;
    private Long reportDefinitionId;
    private String reportCode;
    private Long reportVersionId;
    private String selectionMode;
    private Long routeBindingId;
    private Long scheduledTaskScheduleId;
    private String scheduleName;
    private String timezone;
    private String cronExpression;
    private String parametersJson;
    private Long executionPrincipalId;
    private String notificationPolicyJson;
    private String sharePolicyJson;
    private String status;
    private Long lastExecutionId;
    private Long lastSnapshotId;
    private Instant lastTriggerAt;
    private Instant nextTriggerAt;
    private Long createdBy;
    private Long updatedBy;
    private Instant createdAt;
    private Instant updatedAt;
    private Long versionNo;

    public Long getId() { return id; }
    public void setId(Long value) { id = value; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long value) { tenantId = value; }
    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long value) { sourceAppId = value; }
    public Long getReportDefinitionId() { return reportDefinitionId; }
    public void setReportDefinitionId(Long value) { reportDefinitionId = value; }
    public String getReportCode() { return reportCode; }
    public void setReportCode(String value) { reportCode = value; }
    public Long getReportVersionId() { return reportVersionId; }
    public void setReportVersionId(Long value) { reportVersionId = value; }
    public String getSelectionMode() { return selectionMode; }
    public void setSelectionMode(String value) { selectionMode = value; }
    public Long getRouteBindingId() { return routeBindingId; }
    public void setRouteBindingId(Long value) { routeBindingId = value; }
    public Long getScheduledTaskScheduleId() { return scheduledTaskScheduleId; }
    public void setScheduledTaskScheduleId(Long value) { scheduledTaskScheduleId = value; }
    public String getScheduleName() { return scheduleName; }
    public void setScheduleName(String value) { scheduleName = value; }
    public String getTimezone() { return timezone; }
    public void setTimezone(String value) { timezone = value; }
    public String getCronExpression() { return cronExpression; }
    public void setCronExpression(String value) { cronExpression = value; }
    public String getParametersJson() { return parametersJson; }
    public void setParametersJson(String value) { parametersJson = value; }
    public Long getExecutionPrincipalId() { return executionPrincipalId; }
    public void setExecutionPrincipalId(Long value) { executionPrincipalId = value; }
    public String getNotificationPolicyJson() { return notificationPolicyJson; }
    public void setNotificationPolicyJson(String value) { notificationPolicyJson = value; }
    public String getSharePolicyJson() { return sharePolicyJson; }
    public void setSharePolicyJson(String value) { sharePolicyJson = value; }
    public String getStatus() { return status; }
    public void setStatus(String value) { status = value; }
    public Long getLastExecutionId() { return lastExecutionId; }
    public void setLastExecutionId(Long value) { lastExecutionId = value; }
    public Long getLastSnapshotId() { return lastSnapshotId; }
    public void setLastSnapshotId(Long value) { lastSnapshotId = value; }
    public Instant getLastTriggerAt() { return lastTriggerAt; }
    public void setLastTriggerAt(Instant value) { lastTriggerAt = value; }
    public Instant getNextTriggerAt() { return nextTriggerAt; }
    public void setNextTriggerAt(Instant value) { nextTriggerAt = value; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long value) { createdBy = value; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long value) { updatedBy = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { updatedAt = value; }
    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long value) { versionNo = value; }
}
