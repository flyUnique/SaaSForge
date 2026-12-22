package io.saasforge.esign.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "esign_signer", autoResultMap = true)
public class EsignSignerEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField("tenant_id") private Long tenantId;
    @TableField("source_app_id") private Long sourceAppId;
    @TableField("flow_id") private Long flowId;
    @TableField("signer_key") private String signerKey;
    @TableField("signer_type") private String signerType;
    @TableField("signer_role") private String signerRole;
    @TableField("signer_name") private String signerName;
    @TableField("mobile") private String mobile;
    @TableField("email") private String email;
    @TableField("organization_name") private String organizationName;
    @TableField("organization_cert_no") private String organizationCertNo;
    @TableField("legal_representative_name") private String legalRepresentativeName;
    @TableField("operator_name") private String operatorName;
    @TableField("operator_mobile") private String operatorMobile;
    @TableField("ref_type") private String refType;
    @TableField("ref_id") private String refId;
    @TableField("sign_order") private Integer signOrder;
    @TableField("required") private boolean required;
    @TableField("status") private String status;
    @TableField("account_ref_type") private String accountRefType;
    @TableField("account_ref_id") private String accountRefId;
    @TableField("organization_ref_type") private String organizationRefType;
    @TableField("organization_ref_id") private String organizationRefId;
    @TableField("seal_ref_type") private String sealRefType;
    @TableField("seal_ref_id") private String sealRefId;
    @TableField("provider_signer_id") private String providerSignerId;
    @TableField("provider_account_id") private String providerAccountId;
    @TableField("provider_organization_id") private String providerOrganizationId;
    @TableField("provider_seal_id") private String providerSealId;
    @TableField("sign_url") private String signUrl;
    @TableField("sign_url_expires_at") private Instant signUrlExpiresAt;
    @TableField("provider_sms_notice_status") private String providerSmsNoticeStatus;
    @TableField("provider_sms_notice_updated_at") private Instant providerSmsNoticeUpdatedAt;
    @TableField("provider_sms_notice_failure_reason") private String providerSmsNoticeFailureReason;
    @TableField("signed_at") private Instant signedAt;
    @TableField("rejected_at") private Instant rejectedAt;
    @TableField("reject_reason") private String rejectReason;
    @TableField(value = "last_callback_payload", typeHandler = JsonbStringTypeHandler.class)
    private String lastCallbackPayload;
    @Version @TableField("version_no") private Long versionNo;
    @TableField("created_at") private Instant createdAt;
    @TableField("updated_at") private Instant updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public Long getSourceAppId() { return sourceAppId; }
    public void setSourceAppId(Long sourceAppId) { this.sourceAppId = sourceAppId; }
    public Long getFlowId() { return flowId; }
    public void setFlowId(Long flowId) { this.flowId = flowId; }
    public String getSignerKey() { return signerKey; }
    public void setSignerKey(String signerKey) { this.signerKey = signerKey; }
    public String getSignerType() { return signerType; }
    public void setSignerType(String signerType) { this.signerType = signerType; }
    public String getSignerRole() { return signerRole; }
    public void setSignerRole(String signerRole) { this.signerRole = signerRole; }
    public String getSignerName() { return signerName; }
    public void setSignerName(String signerName) { this.signerName = signerName; }
    public String getMobile() { return mobile; }
    public void setMobile(String mobile) { this.mobile = mobile; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getOrganizationName() { return organizationName; }
    public void setOrganizationName(String organizationName) { this.organizationName = organizationName; }
    public String getOrganizationCertNo() { return organizationCertNo; }
    public void setOrganizationCertNo(String organizationCertNo) { this.organizationCertNo = organizationCertNo; }
    public String getLegalRepresentativeName() { return legalRepresentativeName; }
    public void setLegalRepresentativeName(String legalRepresentativeName) { this.legalRepresentativeName = legalRepresentativeName; }
    public String getOperatorName() { return operatorName; }
    public void setOperatorName(String operatorName) { this.operatorName = operatorName; }
    public String getOperatorMobile() { return operatorMobile; }
    public void setOperatorMobile(String operatorMobile) { this.operatorMobile = operatorMobile; }
    public String getRefType() { return refType; }
    public void setRefType(String refType) { this.refType = refType; }
    public String getRefId() { return refId; }
    public void setRefId(String refId) { this.refId = refId; }
    public Integer getSignOrder() { return signOrder; }
    public void setSignOrder(Integer signOrder) { this.signOrder = signOrder; }
    public boolean isRequired() { return required; }
    public void setRequired(boolean required) { this.required = required; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getAccountRefType() { return accountRefType; }
    public void setAccountRefType(String accountRefType) { this.accountRefType = accountRefType; }
    public String getAccountRefId() { return accountRefId; }
    public void setAccountRefId(String accountRefId) { this.accountRefId = accountRefId; }
    public String getOrganizationRefType() { return organizationRefType; }
    public void setOrganizationRefType(String organizationRefType) { this.organizationRefType = organizationRefType; }
    public String getOrganizationRefId() { return organizationRefId; }
    public void setOrganizationRefId(String organizationRefId) { this.organizationRefId = organizationRefId; }
    public String getSealRefType() { return sealRefType; }
    public void setSealRefType(String sealRefType) { this.sealRefType = sealRefType; }
    public String getSealRefId() { return sealRefId; }
    public void setSealRefId(String sealRefId) { this.sealRefId = sealRefId; }
    public String getProviderSignerId() { return providerSignerId; }
    public void setProviderSignerId(String providerSignerId) { this.providerSignerId = providerSignerId; }
    public String getProviderAccountId() { return providerAccountId; }
    public void setProviderAccountId(String providerAccountId) { this.providerAccountId = providerAccountId; }
    public String getProviderOrganizationId() { return providerOrganizationId; }
    public void setProviderOrganizationId(String providerOrganizationId) { this.providerOrganizationId = providerOrganizationId; }
    public String getProviderSealId() { return providerSealId; }
    public void setProviderSealId(String providerSealId) { this.providerSealId = providerSealId; }
    public String getSignUrl() { return signUrl; }
    public void setSignUrl(String signUrl) { this.signUrl = signUrl; }
    public Instant getSignUrlExpiresAt() { return signUrlExpiresAt; }
    public void setSignUrlExpiresAt(Instant signUrlExpiresAt) { this.signUrlExpiresAt = signUrlExpiresAt; }
    public String getProviderSmsNoticeStatus() { return providerSmsNoticeStatus; }
    public void setProviderSmsNoticeStatus(String providerSmsNoticeStatus) { this.providerSmsNoticeStatus = providerSmsNoticeStatus; }
    public Instant getProviderSmsNoticeUpdatedAt() { return providerSmsNoticeUpdatedAt; }
    public void setProviderSmsNoticeUpdatedAt(Instant providerSmsNoticeUpdatedAt) { this.providerSmsNoticeUpdatedAt = providerSmsNoticeUpdatedAt; }
    public String getProviderSmsNoticeFailureReason() { return providerSmsNoticeFailureReason; }
    public void setProviderSmsNoticeFailureReason(String providerSmsNoticeFailureReason) { this.providerSmsNoticeFailureReason = providerSmsNoticeFailureReason; }
    public Instant getSignedAt() { return signedAt; }
    public void setSignedAt(Instant signedAt) { this.signedAt = signedAt; }
    public Instant getRejectedAt() { return rejectedAt; }
    public void setRejectedAt(Instant rejectedAt) { this.rejectedAt = rejectedAt; }
    public String getRejectReason() { return rejectReason; }
    public void setRejectReason(String rejectReason) { this.rejectReason = rejectReason; }
    public String getLastCallbackPayload() { return lastCallbackPayload; }
    public void setLastCallbackPayload(String lastCallbackPayload) { this.lastCallbackPayload = lastCallbackPayload; }
    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long versionNo) { this.versionNo = versionNo; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
