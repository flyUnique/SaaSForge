package io.saasforge.iam.adapter.persistence.mybatis.initialization;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "sys_tenant_app_initialization_template_version", autoResultMap = true)
public class IamTenantAppInitializationTemplateVersionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("template_id")
    private Long templateId;

    @TableField("app_id")
    private Long appId;

    @TableField("version_no")
    private Long versionNo;

    @TableField("status")
    private String status;

    @TableField("description")
    private String description;

    @TableField(value = "role_definitions", typeHandler = JsonbStringTypeHandler.class)
    private String roleDefinitions;

    @TableField(value = "data_scope_definitions", typeHandler = JsonbStringTypeHandler.class)
    private String dataScopeDefinitions;

    @TableField(value = "role_permission_grants", typeHandler = JsonbStringTypeHandler.class)
    private String rolePermissionGrants;

    @TableField(value = "role_data_scope_grants", typeHandler = JsonbStringTypeHandler.class)
    private String roleDataScopeGrants;

    @TableField("created_by_type")
    private String createdByType;

    @TableField("created_by_id")
    private Long createdById;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("published_at")
    private Instant publishedAt;

    @TableField(exist = false)
    private String publicationDigest;

    public String getPublicationDigest() { return publicationDigest; }
    public void setPublicationDigest(String value) { publicationDigest = value; }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTemplateId() {
        return templateId;
    }

    public void setTemplateId(Long templateId) {
        this.templateId = templateId;
    }

    public Long getAppId() {
        return appId;
    }

    public void setAppId(Long appId) {
        this.appId = appId;
    }

    public Long getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(Long versionNo) {
        this.versionNo = versionNo;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getRoleDefinitions() {
        return roleDefinitions;
    }

    public void setRoleDefinitions(String roleDefinitions) {
        this.roleDefinitions = roleDefinitions;
    }

    public String getDataScopeDefinitions() {
        return dataScopeDefinitions;
    }

    public void setDataScopeDefinitions(String dataScopeDefinitions) {
        this.dataScopeDefinitions = dataScopeDefinitions;
    }

    public String getRolePermissionGrants() {
        return rolePermissionGrants;
    }

    public void setRolePermissionGrants(String rolePermissionGrants) {
        this.rolePermissionGrants = rolePermissionGrants;
    }

    public String getRoleDataScopeGrants() {
        return roleDataScopeGrants;
    }

    public void setRoleDataScopeGrants(String roleDataScopeGrants) {
        this.roleDataScopeGrants = roleDataScopeGrants;
    }

    public String getCreatedByType() {
        return createdByType;
    }

    public void setCreatedByType(String createdByType) {
        this.createdByType = createdByType;
    }

    public Long getCreatedById() {
        return createdById;
    }

    public void setCreatedById(Long createdById) {
        this.createdById = createdById;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public void setPublishedAt(Instant publishedAt) {
        this.publishedAt = publishedAt;
    }
}
