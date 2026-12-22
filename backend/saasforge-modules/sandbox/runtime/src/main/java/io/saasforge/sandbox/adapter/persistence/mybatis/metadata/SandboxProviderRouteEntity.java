package io.saasforge.sandbox.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "sandbox_provider_route", autoResultMap = true)
public class SandboxProviderRouteEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField("metadata_scope")
    private String metadataScope;
    @TableField("app_id")
    private Long appId;
    @TableField("code")
    private String code;
    @TableField("route_version")
    private Integer routeVersion;
    @TableField("template_scope")
    private String templateScope;
    @TableField("template_app_id")
    private Long templateAppId;
    @TableField("template_code")
    private String templateCode;
    @TableField("template_version")
    private Integer templateVersion;
    @TableField("template_digest")
    private String templateDigest;
    @TableField("provider_code")
    private String providerCode;
    @TableField("protocol_version")
    private String protocolVersion;
    @TableField("route_digest")
    private String routeDigest;
    @TableField(value = "route_snapshot", typeHandler = JsonbStringTypeHandler.class)
    private String routeSnapshot;
    @TableField("enabled")
    private Boolean enabled;
    @TableField("published_at")
    private Instant publishedAt;
    @TableField("created_at")
    private Instant createdAt;
    @TableField("updated_at")
    private Instant updatedAt;
    @TableField("created_by_type")
    private String createdByType;
    @TableField("created_by_id")
    private Long createdById;
    @TableField("updated_by_type")
    private String updatedByType;
    @TableField("updated_by_id")
    private Long updatedById;
    @TableField("version_no")
    private Long versionNo;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getMetadataScope() {
        return metadataScope;
    }

    public void setMetadataScope(String metadataScope) {
        this.metadataScope = metadataScope;
    }

    public Long getAppId() {
        return appId;
    }

    public void setAppId(Long appId) {
        this.appId = appId;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public Integer getRouteVersion() {
        return routeVersion;
    }

    public void setRouteVersion(Integer routeVersion) {
        this.routeVersion = routeVersion;
    }

    public String getTemplateScope() {
        return templateScope;
    }

    public void setTemplateScope(String templateScope) {
        this.templateScope = templateScope;
    }

    public Long getTemplateAppId() {
        return templateAppId;
    }

    public void setTemplateAppId(Long templateAppId) {
        this.templateAppId = templateAppId;
    }

    public String getTemplateCode() {
        return templateCode;
    }

    public void setTemplateCode(String templateCode) {
        this.templateCode = templateCode;
    }

    public Integer getTemplateVersion() {
        return templateVersion;
    }

    public void setTemplateVersion(Integer templateVersion) {
        this.templateVersion = templateVersion;
    }

    public String getTemplateDigest() {
        return templateDigest;
    }

    public void setTemplateDigest(String templateDigest) {
        this.templateDigest = templateDigest;
    }

    public String getProviderCode() {
        return providerCode;
    }

    public void setProviderCode(String providerCode) {
        this.providerCode = providerCode;
    }

    public String getProtocolVersion() {
        return protocolVersion;
    }

    public void setProtocolVersion(String protocolVersion) {
        this.protocolVersion = protocolVersion;
    }

    public String getRouteDigest() {
        return routeDigest;
    }

    public void setRouteDigest(String routeDigest) {
        this.routeDigest = routeDigest;
    }

    public String getRouteSnapshot() {
        return routeSnapshot;
    }

    public void setRouteSnapshot(String routeSnapshot) {
        this.routeSnapshot = routeSnapshot;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean enabled) {
        this.enabled = enabled;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public void setPublishedAt(Instant publishedAt) {
        this.publishedAt = publishedAt;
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

    public String getUpdatedByType() {
        return updatedByType;
    }

    public void setUpdatedByType(String updatedByType) {
        this.updatedByType = updatedByType;
    }

    public Long getUpdatedById() {
        return updatedById;
    }

    public void setUpdatedById(Long updatedById) {
        this.updatedById = updatedById;
    }

    public Long getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(Long versionNo) {
        this.versionNo = versionNo;
    }
}
