package io.saasforge.reporting.adapter.persistence.mybatis.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("report_version")
public class ReportVersionEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID) private Long id;
    @TableField("app_id") private Long appId;
    @TableField("report_definition_id") private Long reportDefinitionId;
    @TableField("revision_no") private int revisionNo;
    private String status;
    @TableField("schema_version") private int schemaVersion;
    @TableField("definition_json") private String definitionJson;
    @TableField("compiled_plan_json") private String compiledPlanJson;
    @TableField("definition_content_digest") private String definitionContentDigest;
    @TableField("compiled_plan_digest") private String compiledPlanDigest;
    @TableField("renderer_key") private String rendererKey;
    @TableField("renderer_contract_version") private String rendererContractVersion;
    @TableField("validation_json") private String validationJson;
    @TableField("installed_digest") private String installedDigest;
    @TableField("created_by") private Long createdBy;
    @TableField("updated_by") private Long updatedBy;
    @TableField("published_by") private Long publishedBy;
    @TableField("archived_by") private Long archivedBy;
    @TableField("sealed_by") private Long sealedBy;
    @TableField("created_at") private Instant createdAt;
    @TableField("updated_at") private Instant updatedAt;
    @TableField("published_at") private Instant publishedAt;
    @TableField("archived_at") private Instant archivedAt;
    @TableField("sealed_at") private Instant sealedAt;
    @TableField("version_no") private long versionNo;
    public Long getId() { return id; } public void setId(Long value) { id = value; }
    public Long getAppId() { return appId; } public void setAppId(Long value) { appId = value; }
    public Long getReportDefinitionId() { return reportDefinitionId; } public void setReportDefinitionId(Long value) { reportDefinitionId = value; }
    public int getRevisionNo() { return revisionNo; } public void setRevisionNo(int value) { revisionNo = value; }
    public String getStatus() { return status; } public void setStatus(String value) { status = value; }
    public int getSchemaVersion() { return schemaVersion; } public void setSchemaVersion(int value) { schemaVersion = value; }
    public String getDefinitionJson() { return definitionJson; } public void setDefinitionJson(String value) { definitionJson = value; }
    public String getCompiledPlanJson() { return compiledPlanJson; } public void setCompiledPlanJson(String value) { compiledPlanJson = value; }
    public String getDefinitionContentDigest() { return definitionContentDigest; } public void setDefinitionContentDigest(String value) { definitionContentDigest = value; }
    public String getCompiledPlanDigest() { return compiledPlanDigest; } public void setCompiledPlanDigest(String value) { compiledPlanDigest = value; }
    public String getRendererKey() { return rendererKey; } public void setRendererKey(String value) { rendererKey = value; }
    public String getRendererContractVersion() { return rendererContractVersion; } public void setRendererContractVersion(String value) { rendererContractVersion = value; }
    public String getValidationJson() { return validationJson; } public void setValidationJson(String value) { validationJson = value; }
    public String getInstalledDigest() { return installedDigest; } public void setInstalledDigest(String value) { installedDigest = value; }
    public Long getCreatedBy() { return createdBy; } public void setCreatedBy(Long value) { createdBy = value; }
    public Long getUpdatedBy() { return updatedBy; } public void setUpdatedBy(Long value) { updatedBy = value; }
    public Long getPublishedBy() { return publishedBy; } public void setPublishedBy(Long value) { publishedBy = value; }
    public Long getArchivedBy() { return archivedBy; } public void setArchivedBy(Long value) { archivedBy = value; }
    public Long getSealedBy() { return sealedBy; } public void setSealedBy(Long value) { sealedBy = value; }
    public Instant getCreatedAt() { return createdAt; } public void setCreatedAt(Instant value) { createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; } public void setUpdatedAt(Instant value) { updatedAt = value; }
    public Instant getPublishedAt() { return publishedAt; } public void setPublishedAt(Instant value) { publishedAt = value; }
    public Instant getArchivedAt() { return archivedAt; } public void setArchivedAt(Instant value) { archivedAt = value; }
    public Instant getSealedAt() { return sealedAt; } public void setSealedAt(Instant value) { sealedAt = value; }
    public long getVersionNo() { return versionNo; } public void setVersionNo(long value) { versionNo = value; }
}
