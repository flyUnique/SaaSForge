package io.saasforge.externalautomation.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName("external_site_account")
public class ExternalSiteAccountEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID) private Long id;
    @TableField("app_id") private Long appId;
    @TableField("tenant_id") private Long tenantId;
    @TableField("owner_type") private String ownerType;
    @TableField("owner_id") private Long ownerId;
    @TableField("site_code") private String siteCode;
    @TableField("account_alias") private String accountAlias;
    @TableField("account_display_mask") private String accountDisplayMask;
    @TableField("login_id_fingerprint") private String loginIdFingerprint;
    @TableField("auth_mode") private String authMode;
    @TableField(value = "site_profile_payload", typeHandler = JsonbStringTypeHandler.class) private String siteProfilePayload;
    @TableField(value="credential_id",updateStrategy=FieldStrategy.ALWAYS) private Long credentialId;
    @TableField(value="credential_binding_id",updateStrategy=FieldStrategy.ALWAYS) private Long credentialBindingId;
    @TableField("credential_binding_generation") private long credentialBindingGeneration;
    @TableField(value="verified_credential_id",updateStrategy=FieldStrategy.ALWAYS) private Long verifiedCredentialId;
    @TableField(value="verified_material_version",updateStrategy=FieldStrategy.ALWAYS) private Long verifiedMaterialVersion;
    @TableField(value="verified_binding_generation",updateStrategy=FieldStrategy.ALWAYS) private Long verifiedBindingGeneration;
    @TableField("status") private String status;
    @TableField("version_no") private long versionNo;
    @TableField("created_at") private Instant createdAt;
    @TableField("updated_at") private Instant updatedAt;
    @TableField("created_by_type") private String createdByType;
    @TableField("created_by_id") private Long createdById;
    @TableField("updated_by_type") private String updatedByType;
    @TableField(value = "updated_by_id", updateStrategy = FieldStrategy.ALWAYS) private Long updatedById;
    @TableField(value = "updated_execution_reference", updateStrategy = FieldStrategy.ALWAYS) private String updatedExecutionReference;
    public Long getId() { return id; } public void setId(Long id) { this.id = id; }
    public Long getAppId() { return appId; } public void setAppId(Long value) { appId = value; }
    public Long getTenantId() { return tenantId; } public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public String getOwnerType() { return ownerType; } public void setOwnerType(String value) { ownerType = value; }
    public Long getOwnerId() { return ownerId; } public void setOwnerId(Long value) { ownerId = value; }
    public String getSiteCode() { return siteCode; } public void setSiteCode(String siteCode) { this.siteCode = siteCode; }
    public String getAccountAlias() { return accountAlias; } public void setAccountAlias(String value) { accountAlias = value; }
    public String getAccountDisplayMask() { return accountDisplayMask; } public void setAccountDisplayMask(String value) { accountDisplayMask = value; }
    public String getLoginIdFingerprint() { return loginIdFingerprint; } public void setLoginIdFingerprint(String value) { loginIdFingerprint = value; }
    public String getAuthMode() { return authMode; } public void setAuthMode(String value) { authMode = value; }
    public String getSiteProfilePayload() { return siteProfilePayload; } public void setSiteProfilePayload(String value) { siteProfilePayload = value; }
    public String getStatus() { return status; } public void setStatus(String value) { status = value; }
    public long getVersionNo() { return versionNo; } public void setVersionNo(long value) { versionNo = value; }
    public Instant getCreatedAt() { return createdAt; } public void setCreatedAt(Instant value) { createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; } public void setUpdatedAt(Instant value) { updatedAt = value; }
    public String getCreatedByType() { return createdByType; } public void setCreatedByType(String value) { createdByType = value; }
    public Long getCreatedById() { return createdById; } public void setCreatedById(Long value) { createdById = value; }
    public String getUpdatedByType() { return updatedByType; } public void setUpdatedByType(String value) { updatedByType = value; }
    public Long getUpdatedById() { return updatedById; } public void setUpdatedById(Long value) { updatedById = value; }
    public String getUpdatedExecutionReference() { return updatedExecutionReference; } public void setUpdatedExecutionReference(String value) { updatedExecutionReference = value; }
    public Long getCredentialId() {return credentialId;} public void setCredentialId(Long value) {credentialId=value;}
    public Long getCredentialBindingId() {return credentialBindingId;} public void setCredentialBindingId(Long value) {credentialBindingId=value;}
    public long getCredentialBindingGeneration() {return credentialBindingGeneration;} public void setCredentialBindingGeneration(long value) {credentialBindingGeneration=value;}
    public Long getVerifiedCredentialId() {return verifiedCredentialId;} public void setVerifiedCredentialId(Long value) {verifiedCredentialId=value;}
    public Long getVerifiedMaterialVersion() {return verifiedMaterialVersion;} public void setVerifiedMaterialVersion(Long value) {verifiedMaterialVersion=value;}
    public Long getVerifiedBindingGeneration() {return verifiedBindingGeneration;} public void setVerifiedBindingGeneration(Long value) {verifiedBindingGeneration=value;}
}
