package io.saasforge.iam.adapter.persistence.mybatis.permission;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("sys_permission")
public class IamPermissionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField(value = "tenant_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long tenantId;

    @TableField("app_id")
    private Long appId;

    @TableField("metadata_scope")
    private String metadataScope;

    @TableField("permission_code")
    private String permissionCode;

    @TableField("permission_name")
    private String permissionName;

    @TableField("permission_type")
    private String permissionType;

    @TableField("resource_code")
    private String resourceCode;

    @TableField("action_code")
    private String actionCode;

    @TableField("status")
    private String status;

    @TableField("api_key_enabled")
    private Boolean apiKeyEnabled;

    @TableField("api_key_risk_level")
    private String apiKeyRiskLevel;

    @TableField(value = "description", updateStrategy = FieldStrategy.ALWAYS)
    private String description;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;

    @TableField("created_by_type")
    private String createdByType;
    @TableField("created_by_id")
    private Long createdById;
    @TableField("created_execution_reference")
    private String createdExecutionReference;
    @TableField("updated_by_type")
    private String updatedByType;
    @TableField(value = "updated_by_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long updatedById;
    @TableField(value = "updated_execution_reference", updateStrategy = FieldStrategy.ALWAYS)
    private String updatedExecutionReference;
    @TableField("version_no")
    private long versionNo;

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

    public String getMetadataScope() {
        return metadataScope;
    }

    public void setMetadataScope(String metadataScope) {
        this.metadataScope = metadataScope;
    }

    public String getPermissionCode() {
        return permissionCode;
    }

    public void setPermissionCode(String permissionCode) {
        this.permissionCode = permissionCode;
    }

    public String getPermissionName() {
        return permissionName;
    }

    public void setPermissionName(String permissionName) {
        this.permissionName = permissionName;
    }

    public String getPermissionType() {
        return permissionType;
    }

    public void setPermissionType(String permissionType) {
        this.permissionType = permissionType;
    }

    public String getResourceCode() {
        return resourceCode;
    }

    public void setResourceCode(String resourceCode) {
        this.resourceCode = resourceCode;
    }

    public String getActionCode() {
        return actionCode;
    }

    public void setActionCode(String actionCode) {
        this.actionCode = actionCode;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Boolean getApiKeyEnabled() {
        return apiKeyEnabled;
    }

    public void setApiKeyEnabled(Boolean apiKeyEnabled) {
        this.apiKeyEnabled = apiKeyEnabled;
    }

    public String getApiKeyRiskLevel() {
        return apiKeyRiskLevel;
    }

    public void setApiKeyRiskLevel(String apiKeyRiskLevel) {
        this.apiKeyRiskLevel = apiKeyRiskLevel;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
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

    public String getCreatedByType() { return createdByType; }
    public void setCreatedByType(String value) { this.createdByType = value; }
    public Long getCreatedById() { return createdById; }
    public void setCreatedById(Long value) { this.createdById = value; }
    public String getCreatedExecutionReference() { return createdExecutionReference; }
    public void setCreatedExecutionReference(String value) { this.createdExecutionReference = value; }
    public String getUpdatedByType() { return updatedByType; }
    public void setUpdatedByType(String value) { this.updatedByType = value; }
    public Long getUpdatedById() { return updatedById; }
    public void setUpdatedById(Long value) { this.updatedById = value; }
    public String getUpdatedExecutionReference() { return updatedExecutionReference; }
    public void setUpdatedExecutionReference(String value) { this.updatedExecutionReference = value; }
    public long getVersionNo() { return versionNo; }
    public void setVersionNo(long value) { this.versionNo = value; }
}
