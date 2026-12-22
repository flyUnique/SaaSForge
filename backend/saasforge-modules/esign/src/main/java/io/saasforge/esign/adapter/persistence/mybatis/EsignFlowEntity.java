package io.saasforge.esign.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "esign_flow", autoResultMap = true)
public class EsignFlowEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField("tenant_id")
    private Long tenantId;
    @TableField("source_app_id")
    private Long sourceAppId;
    @TableField("provider")
    private String provider;
    @TableField("flow_no")
    private String flowNo;
    @TableField("biz_type")
    private String bizType;
    @TableField("biz_id")
    private String bizId;
    @TableField("source_file_code")
    private String sourceFileCode;
    @TableField("signed_file_code")
    private String signedFileCode;
    @TableField("status")
    private String status;
    @TableField("sign_mode")
    private String signMode;
    @TableField("idempotency_key")
    private String idempotencyKey;
    @TableField("provider_flow_id")
    private String providerFlowId;
    @TableField("provider_file_id")
    private String providerFileId;
    @TableField(value = "last_callback_payload", typeHandler = JsonbStringTypeHandler.class)
    private String lastCallbackPayload;
    @TableField("expires_at")
    private Instant expiresAt;
    @TableField("completed_at")
    private Instant completedAt;
    @TableField("rejected_at")
    private Instant rejectedAt;
    @TableField("cancelled_at")
    private Instant cancelledAt;
    @TableField("archived_at")
    private Instant archivedAt;
    @TableField("last_error")
    private String lastError;
    @Version
    @TableField("version_no")
    private Long versionNo;
    @TableField("created_at")
    private Instant createdAt;
    @TableField("updated_at")
    private Instant updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long sourceAppId) { this.sourceAppId = sourceAppId; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getFlowNo() { return flowNo; }
    public void setFlowNo(String flowNo) { this.flowNo = flowNo; }
    public String getBizType() { return bizType; }
    public void setBizType(String bizType) { this.bizType = bizType; }
    public String getBizId() { return bizId; }
    public void setBizId(String bizId) { this.bizId = bizId; }
    public String getSourceFileCode() { return sourceFileCode; }
    public void setSourceFileCode(String sourceFileCode) { this.sourceFileCode = sourceFileCode; }
    public String getSignedFileCode() { return signedFileCode; }
    public void setSignedFileCode(String signedFileCode) { this.signedFileCode = signedFileCode; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getSignMode() { return signMode; }
    public void setSignMode(String signMode) { this.signMode = signMode; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public String getProviderFlowId() { return providerFlowId; }
    public void setProviderFlowId(String providerFlowId) { this.providerFlowId = providerFlowId; }
    public String getProviderFileId() { return providerFileId; }
    public void setProviderFileId(String providerFileId) { this.providerFileId = providerFileId; }
    public String getLastCallbackPayload() { return lastCallbackPayload; }
    public void setLastCallbackPayload(String lastCallbackPayload) { this.lastCallbackPayload = lastCallbackPayload; }
    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant expiresAt) { this.expiresAt = expiresAt; }
    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant completedAt) { this.completedAt = completedAt; }
    public Instant getRejectedAt() { return rejectedAt; }
    public void setRejectedAt(Instant rejectedAt) { this.rejectedAt = rejectedAt; }
    public Instant getCancelledAt() { return cancelledAt; }
    public void setCancelledAt(Instant cancelledAt) { this.cancelledAt = cancelledAt; }
    public Instant getArchivedAt() { return archivedAt; }
    public void setArchivedAt(Instant archivedAt) { this.archivedAt = archivedAt; }
    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }
    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long versionNo) { this.versionNo = versionNo; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
