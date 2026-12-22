package io.saasforge.authsession.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("auth_refresh_session")
public class AuthRefreshSessionEntity {
    @TableField("authentication_origin")
    private String authenticationOrigin;
    @TableField("origin_source_code")
    private String originSourceCode;
    @TableField("external_identity_id")
    private Long externalIdentityId;
    @TableField("authentication_version")
    private Long authenticationVersion;
    public String getAuthenticationOrigin() { return authenticationOrigin; }
    public void setAuthenticationOrigin(String value) { authenticationOrigin = value; }
    public String getOriginSourceCode() { return originSourceCode; }
    public void setOriginSourceCode(String value) { originSourceCode = value; }
    public Long getExternalIdentityId() { return externalIdentityId; }
    public void setExternalIdentityId(Long value) { externalIdentityId = value; }
    public Long getAuthenticationVersion() { return authenticationVersion; }
    public void setAuthenticationVersion(Long value) { authenticationVersion = value; }

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("app_id")
    private Long appId;

    @TableField("principal_type")
    private String principalType;

    @TableField("principal_id")
    private Long principalId;

    @TableField("client_type")
    private String clientType;

    @TableField("client_code")
    private String clientCode;

    @TableField("status")
    private String status;

    @TableField("absolute_expires_at")
    private Instant absoluteExpiresAt;

    @TableField("idle_expires_at")
    private Instant idleExpiresAt;

    @TableField("last_refreshed_at")
    private Instant lastRefreshedAt;

    @TableField("last_used_at")
    private Instant lastUsedAt;

    @TableField("revoked_at")
    private Instant revokedAt;

    @TableField("revoke_reason")
    private String revokeReason;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;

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

    public String getPrincipalType() {
        return principalType;
    }

    public void setPrincipalType(String principalType) {
        this.principalType = principalType;
    }

    public Long getPrincipalId() {
        return principalId;
    }

    public void setPrincipalId(Long principalId) {
        this.principalId = principalId;
    }

    public String getClientType() {
        return clientType;
    }

    public void setClientType(String clientType) {
        this.clientType = clientType;
    }

    public String getClientCode() {
        return clientCode;
    }

    public void setClientCode(String clientCode) {
        this.clientCode = clientCode;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Instant getAbsoluteExpiresAt() {
        return absoluteExpiresAt;
    }

    public void setAbsoluteExpiresAt(Instant absoluteExpiresAt) {
        this.absoluteExpiresAt = absoluteExpiresAt;
    }

    public Instant getIdleExpiresAt() {
        return idleExpiresAt;
    }

    public void setIdleExpiresAt(Instant idleExpiresAt) {
        this.idleExpiresAt = idleExpiresAt;
    }

    public Instant getLastRefreshedAt() {
        return lastRefreshedAt;
    }

    public void setLastRefreshedAt(Instant lastRefreshedAt) {
        this.lastRefreshedAt = lastRefreshedAt;
    }

    public Instant getLastUsedAt() {
        return lastUsedAt;
    }

    public void setLastUsedAt(Instant lastUsedAt) {
        this.lastUsedAt = lastUsedAt;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }

    public void setRevokedAt(Instant revokedAt) {
        this.revokedAt = revokedAt;
    }

    public String getRevokeReason() {
        return revokeReason;
    }

    public void setRevokeReason(String revokeReason) {
        this.revokeReason = revokeReason;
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
