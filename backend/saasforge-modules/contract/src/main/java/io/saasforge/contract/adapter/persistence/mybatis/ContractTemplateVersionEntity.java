package io.saasforge.contract.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "contract_template_version", autoResultMap = true)
public class ContractTemplateVersionEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    @TableField("app_id") private Long appId;
    @TableField("template_id") private Long templateId;
    @TableField("version_no") private Integer versionNo;
    @TableField("version_name") private String versionName;
    @TableField("status") private String status;
    @TableField("document_template_id") private Long documentTemplateId;
    @TableField("document_revision_id") private Long documentRevisionId;
    @TableField("document_mapping_id") private Long documentMappingId;
    @TableField(value = "variable_schema", typeHandler = JsonbStringTypeHandler.class) private String variableSchema;
    @TableField(value = "signer_schema", typeHandler = JsonbStringTypeHandler.class) private String signerSchema;
    @TableField(value = "sign_field_schema", typeHandler = JsonbStringTypeHandler.class) private String signFieldSchema;
    @TableField(value = "sample_data", typeHandler = JsonbStringTypeHandler.class) private String sampleData;
    @TableField("validation_status") private String validationStatus;
    @TableField(value = "validation_errors", typeHandler = JsonbStringTypeHandler.class) private String validationErrors;
    @TableField("change_summary") private String changeSummary;
    @TableField("created_by") private Long createdBy;
    @TableField("updated_by") private Long updatedBy;
    @TableField("submitted_by") private Long submittedBy;
    @TableField("published_by") private Long publishedBy;
    @TableField("retired_by") private Long retiredBy;
    @TableField("created_at") private Instant createdAt;
    @TableField("updated_at") private Instant updatedAt;
    @TableField("submitted_at") private Instant submittedAt;
    @TableField("published_at") private Instant publishedAt;
    @TableField("retired_at") private Instant retiredAt;
    @Version
    @TableField("row_version_no") private Long rowVersionNo;
    @TableField("preview_input_hash") private String previewInputHash;
    @TableField("preview_pdf_checksum") private String previewPdfChecksum;
    @TableField("preview_page_count") private Integer previewPageCount;
    @TableField("previewed_at") private Instant previewedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAppId() { return appId; }
    public void setAppId(Long appId) { this.appId = appId; }
    public Long getTemplateId() { return templateId; }
    public void setTemplateId(Long templateId) { this.templateId = templateId; }
    public Integer getVersionNo() { return versionNo; }
    public void setVersionNo(Integer versionNo) { this.versionNo = versionNo; }
    public String getVersionName() { return versionName; }
    public void setVersionName(String versionName) { this.versionName = versionName; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Long getDocumentTemplateId() { return documentTemplateId; }
    public void setDocumentTemplateId(Long value) { this.documentTemplateId = value; }
    public Long getDocumentRevisionId() { return documentRevisionId; }
    public void setDocumentRevisionId(Long value) { this.documentRevisionId = value; }
    public Long getDocumentMappingId() { return documentMappingId; }
    public void setDocumentMappingId(Long value) { this.documentMappingId = value; }
    public String getVariableSchema() { return variableSchema; }
    public void setVariableSchema(String value) { this.variableSchema = value; }
    public String getSignerSchema() { return signerSchema; }
    public void setSignerSchema(String value) { this.signerSchema = value; }
    public String getSignFieldSchema() { return signFieldSchema; }
    public void setSignFieldSchema(String value) { this.signFieldSchema = value; }
    public String getSampleData() { return sampleData; }
    public void setSampleData(String value) { this.sampleData = value; }
    public String getValidationStatus() { return validationStatus; }
    public void setValidationStatus(String value) { this.validationStatus = value; }
    public String getValidationErrors() { return validationErrors; }
    public void setValidationErrors(String value) { this.validationErrors = value; }
    public String getChangeSummary() { return changeSummary; }
    public void setChangeSummary(String value) { this.changeSummary = value; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long value) { this.createdBy = value; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long value) { this.updatedBy = value; }
    public Long getSubmittedBy() { return submittedBy; }
    public void setSubmittedBy(Long value) { this.submittedBy = value; }
    public Long getPublishedBy() { return publishedBy; }
    public void setPublishedBy(Long value) { this.publishedBy = value; }
    public Long getRetiredBy() { return retiredBy; }
    public void setRetiredBy(Long value) { this.retiredBy = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { this.createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { this.updatedAt = value; }
    public Instant getSubmittedAt() { return submittedAt; }
    public void setSubmittedAt(Instant value) { this.submittedAt = value; }
    public Instant getPublishedAt() { return publishedAt; }
    public void setPublishedAt(Instant value) { this.publishedAt = value; }
    public Instant getRetiredAt() { return retiredAt; }
    public void setRetiredAt(Instant value) { this.retiredAt = value; }
    public Long getRowVersionNo() { return rowVersionNo; }
    public void setRowVersionNo(Long value) { this.rowVersionNo = value; }
    public String getPreviewInputHash() { return previewInputHash; }
    public void setPreviewInputHash(String value) { this.previewInputHash = value; }
    public String getPreviewPdfChecksum() { return previewPdfChecksum; }
    public void setPreviewPdfChecksum(String value) { this.previewPdfChecksum = value; }
    public Integer getPreviewPageCount() { return previewPageCount; }
    public void setPreviewPageCount(Integer value) { this.previewPageCount = value; }
    public Instant getPreviewedAt() { return previewedAt; }
    public void setPreviewedAt(Instant value) { this.previewedAt = value; }
}
