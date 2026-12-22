package io.saasforge.credential.adapter.persistence.mybatis.oauth;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "oauth_token_set", autoResultMap = true)
public class OAuthTokenSetEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField(value = "app_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long appId;
    @TableField(value = "tenant_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long tenantId;
    @TableField(value = "credential_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long credentialId;
    @TableField(value = "credential_version", updateStrategy = FieldStrategy.ALWAYS)
    private Long credentialVersion;
    @TableField(value = "policy_generation", updateStrategy = FieldStrategy.ALWAYS)
    private Long policyGeneration;
    @TableField(value = "cache_owner", updateStrategy = FieldStrategy.ALWAYS)
    private String cacheOwner;
    @TableField(value = "connection_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long connectionId;
    @TableField(value = "connection_generation", updateStrategy = FieldStrategy.ALWAYS)
    private Long connectionGeneration;
    @TableField(value = "binding_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long bindingId;
    @TableField(value = "binding_generation", updateStrategy = FieldStrategy.ALWAYS)
    private Long bindingGeneration;
    @TableField(value = "requested_scopes", updateStrategy = FieldStrategy.ALWAYS, typeHandler = JsonbStringTypeHandler.class)
    private String requestedScopes;
    @TableField(value = "cache_key", updateStrategy = FieldStrategy.ALWAYS)
    private String cacheKey;
    @TableField(value = "token_version", updateStrategy = FieldStrategy.ALWAYS)
    private Long tokenVersion;
    @TableField(value = "ciphertext", updateStrategy = FieldStrategy.ALWAYS)
    private String ciphertext;
    @TableField(value = "nonce", updateStrategy = FieldStrategy.ALWAYS)
    private String nonce;
    @TableField(value = "key_version", updateStrategy = FieldStrategy.ALWAYS)
    private String keyVersion;
    @TableField(value = "expires_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant expiresAt;
    @TableField(value = "refresh_after", updateStrategy = FieldStrategy.ALWAYS)
    private Instant refreshAfter;
    @TableField(value = "scopes", updateStrategy = FieldStrategy.ALWAYS, typeHandler = JsonbStringTypeHandler.class)
    private String scopes;
    @TableField(value = "audience", updateStrategy = FieldStrategy.ALWAYS)
    private String audience;
    @TableField(value = "tls_identity", updateStrategy = FieldStrategy.ALWAYS)
    private String tlsIdentity;
    @TableField(value = "state", updateStrategy = FieldStrategy.ALWAYS)
    private String state;
    @TableField(value = "operation_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long operationId;
    @TableField(value = "execution_reference", updateStrategy = FieldStrategy.ALWAYS)
    private String executionReference;
    @TableField(value = "created_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant createdAt;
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

    public Long getCredentialVersion() { return credentialVersion; }
    public void setCredentialVersion(Long value) { credentialVersion = value; }

    public Long getPolicyGeneration() { return policyGeneration; }
    public void setPolicyGeneration(Long value) { policyGeneration = value; }

    public String getCacheOwner() { return cacheOwner; }
    public void setCacheOwner(String value) { cacheOwner = value; }

    public Long getConnectionId() { return connectionId; }
    public void setConnectionId(Long value) { connectionId = value; }

    public Long getConnectionGeneration() { return connectionGeneration; }
    public void setConnectionGeneration(Long value) { connectionGeneration = value; }

    public Long getBindingId() { return bindingId; }
    public void setBindingId(Long value) { bindingId = value; }

    public Long getBindingGeneration() { return bindingGeneration; }
    public void setBindingGeneration(Long value) { bindingGeneration = value; }

    public String getRequestedScopes() { return requestedScopes; }
    public void setRequestedScopes(String value) { requestedScopes = value; }

    public String getCacheKey() { return cacheKey; }
    public void setCacheKey(String value) { cacheKey = value; }

    public Long getTokenVersion() { return tokenVersion; }
    public void setTokenVersion(Long value) { tokenVersion = value; }

    public String getCiphertext() { return ciphertext; }
    public void setCiphertext(String value) { ciphertext = value; }

    public String getNonce() { return nonce; }
    public void setNonce(String value) { nonce = value; }

    public String getKeyVersion() { return keyVersion; }
    public void setKeyVersion(String value) { keyVersion = value; }

    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant value) { expiresAt = value; }

    public Instant getRefreshAfter() { return refreshAfter; }
    public void setRefreshAfter(Instant value) { refreshAfter = value; }

    public String getScopes() { return scopes; }
    public void setScopes(String value) { scopes = value; }

    public String getAudience() { return audience; }
    public void setAudience(String value) { audience = value; }

    public String getTlsIdentity() { return tlsIdentity; }
    public void setTlsIdentity(String value) { tlsIdentity = value; }

    public String getState() { return state; }
    public void setState(String value) { state = value; }

    public Long getOperationId() { return operationId; }
    public void setOperationId(Long value) { operationId = value; }

    public String getExecutionReference() { return executionReference; }
    public void setExecutionReference(String value) { executionReference = value; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { createdAt = value; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { updatedAt = value; }

    @Override public String toString() { return "OAuthTokenSetEntity[REDACTED]"; }
}
