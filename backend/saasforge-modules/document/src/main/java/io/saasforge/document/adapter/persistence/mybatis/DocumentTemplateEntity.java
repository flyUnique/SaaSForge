package io.saasforge.document.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "document_template", autoResultMap = true)
public class DocumentTemplateEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("app_id")
    private Long appId;

    @TableField("template_code")
    private String templateCode;

    @TableField("template_version")
    private String templateVersion;

    @TableField("template_name")
    private String templateName;

    @TableField("template_type")
    private String templateType;

    @TableField("source_type")
    private String sourceType;

    @TableField("file_tenant_id")
    private Long fileTenantId;

    @TableField("file_code")
    private String fileCode;

    @TableField("local_path")
    private String localPath;

    @TableField("content_type")
    private String contentType;

    @TableField("checksum_sha256")
    private String checksumSha256;

    @TableField("status")
    private String status;

    @TableField(value = "config_payload", typeHandler = JsonbStringTypeHandler.class)
    private String configPayload;

    @TableField("created_by_type")
    private String createdByType;

    @TableField("created_by_id")
    private Long createdById;

    @TableField("created_execution_reference")
    private String createdExecutionReference;


    @TableField("updated_by_type")
    private String updatedByType;

    @TableField("updated_by_id")
    private Long updatedById;

    @TableField("updated_execution_reference")
    private String updatedExecutionReference;


    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;

    @Version
    @TableField("version_no")
    private Long versionNo;

    @TableField("installation_only")
    private Boolean installationOnly;

    @TableField("published_revision_id")
    private Long publishedRevisionId;

    public Boolean getInstallationOnly() { return installationOnly; }
    public void setInstallationOnly(Boolean installationOnly) { this.installationOnly = installationOnly; }
    public Long getPublishedRevisionId() { return publishedRevisionId; }
    public void setPublishedRevisionId(Long publishedRevisionId) { this.publishedRevisionId = publishedRevisionId; }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getAppId() {
        return appId;
    }

    public void setAppId(Long appId) {
        this.appId = appId;
    }

    public String getTemplateCode() {
        return templateCode;
    }

    public void setTemplateCode(String templateCode) {
        this.templateCode = templateCode;
    }

    public String getTemplateVersion() {
        return templateVersion;
    }

    public void setTemplateVersion(String templateVersion) {
        this.templateVersion = templateVersion;
    }

    public String getTemplateName() {
        return templateName;
    }

    public void setTemplateName(String templateName) {
        this.templateName = templateName;
    }

    public String getTemplateType() {
        return templateType;
    }

    public void setTemplateType(String templateType) {
        this.templateType = templateType;
    }

    public String getSourceType() {
        return sourceType;
    }

    public void setSourceType(String sourceType) {
        this.sourceType = sourceType;
    }

    public Long getFileTenantId() {
        return fileTenantId;
    }

    public void setFileTenantId(Long fileTenantId) {
        this.fileTenantId = fileTenantId;
    }

    public String getFileCode() {
        return fileCode;
    }

    public void setFileCode(String fileCode) {
        this.fileCode = fileCode;
    }

    public String getLocalPath() {
        return localPath;
    }

    public void setLocalPath(String localPath) {
        this.localPath = localPath;
    }

    public String getContentType() {
        return contentType;
    }

    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    public String getChecksumSha256() {
        return checksumSha256;
    }

    public void setChecksumSha256(String checksumSha256) {
        this.checksumSha256 = checksumSha256;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getConfigPayload() {
        return configPayload;
    }

    public void setConfigPayload(String configPayload) {
        this.configPayload = configPayload;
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
    public String getCreatedByType() { return createdByType; }
    public void setCreatedByType(String value) { createdByType = value; }
    public Long getCreatedById() { return createdById; }
    public void setCreatedById(Long value) { createdById = value; }
    public String getCreatedExecutionReference() { return createdExecutionReference; }
    public void setCreatedExecutionReference(String value) { createdExecutionReference = value; }
    public String getUpdatedByType() { return updatedByType; }
    public void setUpdatedByType(String value) { updatedByType = value; }
    public Long getUpdatedById() { return updatedById; }
    public void setUpdatedById(Long value) { updatedById = value; }
    public String getUpdatedExecutionReference() { return updatedExecutionReference; }
    public void setUpdatedExecutionReference(String value) { updatedExecutionReference = value; }
}
