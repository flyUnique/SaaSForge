package io.saasforge.credential.adapter.persistence.mybatis.oauth;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "oauth_connection", autoResultMap = true)
public class OAuthConnectionEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField(value = "app_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long appId;
    @TableField(value = "tenant_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long tenantId;
    @TableField(value = "credential_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long credentialId;
    @TableField(value = "registration_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long registrationId;
    @TableField(value = "connection_code", updateStrategy = FieldStrategy.ALWAYS)
    private String connectionCode;
    @TableField(value = "consent_scopes", updateStrategy = FieldStrategy.ALWAYS, typeHandler = JsonbStringTypeHandler.class)
    private String consentScopes;
    @TableField(value = "consent_audiences", updateStrategy = FieldStrategy.ALWAYS, typeHandler = JsonbStringTypeHandler.class)
    private String consentAudiences;
    @TableField(value = "audience", updateStrategy = FieldStrategy.ALWAYS)
    private String audience;
    @TableField(value = "authorized_tls_identity", updateStrategy = FieldStrategy.ALWAYS)
    private String authorizedTlsIdentity;
    @TableField(value = "status", updateStrategy = FieldStrategy.ALWAYS)
    private String status;
    @TableField(value = "generation", updateStrategy = FieldStrategy.ALWAYS)
    private Long generation;
    @TableField(value = "refresh_grant_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long refreshGrantId;
    @TableField(value = "version_no", updateStrategy = FieldStrategy.ALWAYS)
    private Long versionNo;
    @TableField(value = "created_by_type", updateStrategy = FieldStrategy.ALWAYS)
    private String createdByType;
    @TableField(value = "created_by_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long createdById;
    @TableField(value = "created_execution_reference", updateStrategy = FieldStrategy.ALWAYS)
    private String createdExecutionReference;
    @TableField(value = "created_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant createdAt;
    @TableField(value = "updated_by_type", updateStrategy = FieldStrategy.ALWAYS)
    private String updatedByType;
    @TableField(value = "updated_by_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long updatedById;
    @TableField(value = "updated_execution_reference", updateStrategy = FieldStrategy.ALWAYS)
    private String updatedExecutionReference;
    @TableField(value = "updated_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant updatedAt;

    public Long getId() { return id; }
    public void setId(Long value) { id = value; }

    public Long getAppId() { return appId; }
    public void setAppId(Long value) { appId = value; }

    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long value) { tenantId = value; }

    public Long getCredentialId() { return credentialId; }
    public void setCredentialId(Long value) { credentialId = value; }

    public Long getRegistrationId() { return registrationId; }
    public void setRegistrationId(Long value) { registrationId = value; }

    public String getConnectionCode() { return connectionCode; }
    public void setConnectionCode(String value) { connectionCode = value; }

    public String getConsentScopes() { return consentScopes; }
    public void setConsentScopes(String value) { consentScopes = value; }

    public String getConsentAudiences() { return consentAudiences; }
    public void setConsentAudiences(String value) { consentAudiences = value; }

    public String getAudience() { return audience; }
    public void setAudience(String value) { audience = value; }

    public String getAuthorizedTlsIdentity() { return authorizedTlsIdentity; }
    public void setAuthorizedTlsIdentity(String value) { authorizedTlsIdentity = value; }

    public String getStatus() { return status; }
    public void setStatus(String value) { status = value; }

    public Long getGeneration() { return generation; }
    public void setGeneration(Long value) { generation = value; }

    public Long getRefreshGrantId() { return refreshGrantId; }
    public void setRefreshGrantId(Long value) { refreshGrantId = value; }

    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long value) { versionNo = value; }

    public String getCreatedByType() { return createdByType; }
    public void setCreatedByType(String value) { createdByType = value; }

    public Long getCreatedById() { return createdById; }
    public void setCreatedById(Long value) { createdById = value; }

    public String getCreatedExecutionReference() { return createdExecutionReference; }
    public void setCreatedExecutionReference(String value) { createdExecutionReference = value; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { createdAt = value; }

    public String getUpdatedByType() { return updatedByType; }
    public void setUpdatedByType(String value) { updatedByType = value; }

    public Long getUpdatedById() { return updatedById; }
    public void setUpdatedById(Long value) { updatedById = value; }

    public String getUpdatedExecutionReference() { return updatedExecutionReference; }
    public void setUpdatedExecutionReference(String value) { updatedExecutionReference = value; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { updatedAt = value; }

    @Override public String toString() { return "OAuthConnectionEntity[REDACTED]"; }
}
