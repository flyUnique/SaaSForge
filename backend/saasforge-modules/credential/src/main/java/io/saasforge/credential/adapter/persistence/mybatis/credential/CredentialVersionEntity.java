package io.saasforge.credential.adapter.persistence.mybatis.credential;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("credential_version")
public class CredentialVersionEntity {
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
    @TableField("material_version")
    private Long materialVersion;
    @TableField("material_kind")
    private String kind;
    @TableField("expires_at")
    private Instant expiresAt;
    @TableField("actor_type")
    private String actorType;
    @TableField("actor_id")
    private Long actorId;
    @TableField("execution_reference")
    private String executionReference;
    @TableField("created_at")
    private Instant createdAt;

    @TableField("material_expires_at")
    private Instant materialExpiresAt;
    @TableField("signing_algorithm")
    private String signingAlgorithm;
    @TableField("client_authentication")
    private String clientAuthentication;
    @TableField("certificate_fingerprint")
    private String certificateFingerprint;

    @TableField(value = "symmetric_signing_key_bytes", select = false, insertStrategy = FieldStrategy.NOT_NULL)
    private Integer symmetricSigningKeyBytes;

    @TableField(value = "cloud_vendor", select = false, insertStrategy = FieldStrategy.NOT_NULL)
    private String cloudVendor;

    public String getCloudVendor() { return cloudVendor; }
    public void setCloudVendor(String value) { cloudVendor = value; }

    public Integer getSymmetricSigningKeyBytes() { return symmetricSigningKeyBytes; }
    public void setSymmetricSigningKeyBytes(Integer value) { symmetricSigningKeyBytes = value; }

    public Instant getMaterialExpiresAt() { return materialExpiresAt; }
    public void setMaterialExpiresAt(Instant value) { materialExpiresAt = value; }

    public String getSigningAlgorithm() { return signingAlgorithm; }
    public void setSigningAlgorithm(String value) { signingAlgorithm = value; }

    public String getClientAuthentication() { return clientAuthentication; }
    public void setClientAuthentication(String value) { clientAuthentication = value; }

    public String getCertificateFingerprint() { return certificateFingerprint; }
    public void setCertificateFingerprint(String value) { certificateFingerprint = value; }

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

    public Long getMaterialVersion() { return materialVersion; }
    public void setMaterialVersion(Long value) { materialVersion = value; }

    public String getKind() { return kind; }
    public void setKind(String value) { kind = value; }

    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant value) { expiresAt = value; }

    public String getActorType() { return actorType; }
    public void setActorType(String value) { actorType = value; }

    public Long getActorId() { return actorId; }
    public void setActorId(Long value) { actorId = value; }

    public String getExecutionReference() { return executionReference; }
    public void setExecutionReference(String value) { executionReference = value; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { createdAt = value; }
}
