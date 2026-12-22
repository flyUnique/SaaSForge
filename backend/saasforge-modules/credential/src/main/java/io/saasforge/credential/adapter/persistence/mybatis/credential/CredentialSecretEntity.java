package io.saasforge.credential.adapter.persistence.mybatis.credential;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("credential_secret")
public class CredentialSecretEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField(value = "owner_scope", insertStrategy = FieldStrategy.NOT_NULL)
    private String ownerScope;
    @TableField(value = "app_id", insertStrategy = FieldStrategy.ALWAYS)
    private Long appId;
    @TableField(value = "tenant_id", insertStrategy = FieldStrategy.ALWAYS)
    private Long tenantId;
    @TableField("credential_id")
    private Long credentialId;
    @TableField("version_id")
    private Long versionId;
    @TableField("material_version")
    private Long materialVersion;
    @TableField("ciphertext")
    private String ciphertext;
    @TableField("nonce")
    private String nonce;
    @TableField("key_version")
    private String keyVersion;
    @TableField("wrap_version")
    private Long wrapVersion;
    @TableField("material_state")
    private String materialState;
    @TableField("destroy_after")
    private Instant destroyAfter;
    @TableField("write_execution_reference")
    private String writeExecutionReference;
    @TableField("created_at")
    private Instant createdAt;
    @TableField("updated_at")
    private Instant updatedAt;

    public Long getId() { return id; }
    public void setId(Long value) { id = value; }

    public String getOwnerScope() { return ownerScope; }
    public void setOwnerScope(String value) { ownerScope = value; }

    public Long getAppId() { return appId; }
    public void setAppId(Long value) { appId = value; }

    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long value) { tenantId = value; }

    public Long getCredentialId() { return credentialId; }
    public void setCredentialId(Long value) { credentialId = value; }

    public Long getVersionId() { return versionId; }
    public void setVersionId(Long value) { versionId = value; }

    public Long getMaterialVersion() { return materialVersion; }
    public void setMaterialVersion(Long value) { materialVersion = value; }

    public String getCiphertext() { return ciphertext; }
    public void setCiphertext(String value) { ciphertext = value; }

    public String getNonce() { return nonce; }
    public void setNonce(String value) { nonce = value; }

    public String getKeyVersion() { return keyVersion; }
    public void setKeyVersion(String value) { keyVersion = value; }

    public Long getWrapVersion() { return wrapVersion; }
    public void setWrapVersion(Long value) { wrapVersion = value; }

    public String getMaterialState() { return materialState; }
    public void setMaterialState(String value) { materialState = value; }

    public Instant getDestroyAfter() { return destroyAfter; }
    public void setDestroyAfter(Instant value) { destroyAfter = value; }

    public String getWriteExecutionReference() { return writeExecutionReference; }
    public void setWriteExecutionReference(String value) { writeExecutionReference = value; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { createdAt = value; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { updatedAt = value; }

    @Override public String toString() { return "CredentialSecretEntity[REDACTED]"; }
}
