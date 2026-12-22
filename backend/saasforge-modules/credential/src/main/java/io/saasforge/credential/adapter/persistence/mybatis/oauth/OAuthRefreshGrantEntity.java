package io.saasforge.credential.adapter.persistence.mybatis.oauth;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "oauth_refresh_grant", autoResultMap = true)
public class OAuthRefreshGrantEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField(value = "app_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long appId;
    @TableField(value = "tenant_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long tenantId;
    @TableField(value = "connection_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long connectionId;
    @TableField(value = "refresh_version", updateStrategy = FieldStrategy.ALWAYS)
    private Long refreshVersion;
    @TableField(value = "generation", updateStrategy = FieldStrategy.ALWAYS)
    private Long generation;
    @TableField(value = "ciphertext", updateStrategy = FieldStrategy.ALWAYS)
    private String ciphertext;
    @TableField(value = "nonce", updateStrategy = FieldStrategy.ALWAYS)
    private String nonce;
    @TableField(value = "key_version", updateStrategy = FieldStrategy.ALWAYS)
    private String keyVersion;
    @TableField(value = "consent_scopes", updateStrategy = FieldStrategy.ALWAYS, typeHandler = JsonbStringTypeHandler.class)
    private String consentScopes;
    @TableField(value = "state", updateStrategy = FieldStrategy.ALWAYS)
    private String state;
    @TableField(value = "operation_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long operationId;
    @TableField(value = "deadline", updateStrategy = FieldStrategy.ALWAYS)
    private Instant deadline;
    @TableField(value = "expires_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant expiresAt;
    @TableField(value = "version_no", updateStrategy = FieldStrategy.ALWAYS)
    private Long versionNo;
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

    public Long getConnectionId() { return connectionId; }
    public void setConnectionId(Long value) { connectionId = value; }

    public Long getRefreshVersion() { return refreshVersion; }
    public void setRefreshVersion(Long value) { refreshVersion = value; }

    public Long getGeneration() { return generation; }
    public void setGeneration(Long value) { generation = value; }

    public String getCiphertext() { return ciphertext; }
    public void setCiphertext(String value) { ciphertext = value; }

    public String getNonce() { return nonce; }
    public void setNonce(String value) { nonce = value; }

    public String getKeyVersion() { return keyVersion; }
    public void setKeyVersion(String value) { keyVersion = value; }

    public String getConsentScopes() { return consentScopes; }
    public void setConsentScopes(String value) { consentScopes = value; }

    public String getState() { return state; }
    public void setState(String value) { state = value; }

    public Long getOperationId() { return operationId; }
    public void setOperationId(Long value) { operationId = value; }

    public Instant getDeadline() { return deadline; }
    public void setDeadline(Instant value) { deadline = value; }

    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant value) { expiresAt = value; }

    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long value) { versionNo = value; }

    public String getExecutionReference() { return executionReference; }
    public void setExecutionReference(String value) { executionReference = value; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { createdAt = value; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { updatedAt = value; }

    @Override public String toString() { return "OAuthRefreshGrantEntity[REDACTED]"; }
}
