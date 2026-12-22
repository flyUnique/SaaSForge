package io.saasforge.iam.adapter.persistence.mybatis.initialization;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "sys_tenant_app_initialization_execution", autoResultMap = true)
public class IamTenantAppInitializationExecutionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("app_id")
    private Long appId;

    @TableField("template_id")
    private Long templateId;

    @TableField("template_version_id")
    private Long templateVersionId;

    @TableField("status")
    private String status;

    @TableField("trigger_mode")
    private String triggerMode;

    @TableField(value = "async_job_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long asyncJobId;

    @TableField("idempotency_key")
    private String idempotencyKey;

    @TableField(value = "summary", typeHandler = JsonbStringTypeHandler.class)
    private String summary;

    @TableField(value = "error_summary", updateStrategy = FieldStrategy.ALWAYS)
    private String errorSummary;

    @TableField("triggered_by_type")
    private String triggeredByType;

    @TableField("triggered_by_id")
    private Long triggeredById;

    @TableField(value = "started_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant startedAt;

    @TableField(value = "finished_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant finishedAt;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;

    @Version
    @TableField("version_no")
    private Long versionNo;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getAppId() {
        return appId;
    }

    public void setAppId(Long appId) {
        this.appId = appId;
    }

    public Long getTemplateId() {
        return templateId;
    }

    public void setTemplateId(Long templateId) {
        this.templateId = templateId;
    }

    public Long getTemplateVersionId() {
        return templateVersionId;
    }

    public void setTemplateVersionId(Long templateVersionId) {
        this.templateVersionId = templateVersionId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getTriggerMode() {
        return triggerMode;
    }

    public void setTriggerMode(String triggerMode) {
        this.triggerMode = triggerMode;
    }

    public Long getAsyncJobId() {
        return asyncJobId;
    }

    public void setAsyncJobId(Long asyncJobId) {
        this.asyncJobId = asyncJobId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }

    public String getErrorSummary() {
        return errorSummary;
    }

    public void setErrorSummary(String errorSummary) {
        this.errorSummary = errorSummary;
    }

    public String getTriggeredByType() {
        return triggeredByType;
    }

    public void setTriggeredByType(String triggeredByType) {
        this.triggeredByType = triggeredByType;
    }

    public Long getTriggeredById() {
        return triggeredById;
    }

    public void setTriggeredById(Long triggeredById) {
        this.triggeredById = triggeredById;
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

    public Long getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(Long versionNo) {
        this.versionNo = versionNo;
    }
}
