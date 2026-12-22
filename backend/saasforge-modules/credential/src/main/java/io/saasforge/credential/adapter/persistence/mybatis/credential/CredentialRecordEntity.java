package io.saasforge.credential.adapter.persistence.mybatis.credential;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("credential")
public class CredentialRecordEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField(value = "owner_scope", insertStrategy = FieldStrategy.NOT_NULL)
    private String ownerScope;
    @TableField(value = "app_id", insertStrategy = FieldStrategy.ALWAYS)
    private Long appId;
    @TableField(value = "tenant_id", insertStrategy = FieldStrategy.ALWAYS)
    private Long tenantId;
    @TableField("credential_code")
    private String code;
    @TableField("credential_name")
    private String name;
    @TableField("material_kind")
    private String kind;
    @TableField(exist = false)
    private String cloudVendor;
    @TableField("status")
    private String status;
    @TableField("current_version")
    private Long currentVersion;
    @TableField("policy_generation")
    private Long policyGeneration;
    @TableField("version_no")
    private Long versionNo;
    @TableField("expires_at")
    private Instant expiresAt;
    @TableField("created_by_type")
    private String createdByType;
    @TableField("created_by_id")
    private Long createdById;
    @TableField("created_execution_reference")
    private String createdExecutionReference;
    @TableField("created_at")
    private Instant createdAt;
    @TableField("updated_by_type")
    private String updatedByType;
    @TableField("updated_by_id")
    private Long updatedById;
    @TableField("updated_execution_reference")
    private String updatedExecutionReference;
    @TableField("updated_at")
    private Instant updatedAt;

    public String getCloudVendor() { return cloudVendor; }
    public void setCloudVendor(String value) { cloudVendor = value; }

    public Long getId() { return id; }
    public void setId(Long value) { id = value; }

    public String getOwnerScope() { return ownerScope; }
    public void setOwnerScope(String value) { ownerScope = value; }

    public Long getAppId() { return appId; }
    public void setAppId(Long value) { appId = value; }

    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long value) { tenantId = value; }

    public String getCode() { return code; }
    public void setCode(String value) { code = value; }

    public String getName() { return name; }
    public void setName(String value) { name = value; }

    public String getKind() { return kind; }
    public void setKind(String value) { kind = value; }

    public String getStatus() { return status; }
    public void setStatus(String value) { status = value; }

    public Long getCurrentVersion() { return currentVersion; }
    public void setCurrentVersion(Long value) { currentVersion = value; }

    public Long getPolicyGeneration() { return policyGeneration; }
    public void setPolicyGeneration(Long value) { policyGeneration = value; }

    public Long getVersionNo() { return versionNo; }
    public void setVersionNo(Long value) { versionNo = value; }

    public Instant getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Instant value) { expiresAt = value; }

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
}
