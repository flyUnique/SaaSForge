package io.saasforge.document.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "document_template_mapping", autoResultMap = true)
public class DocumentTemplateMappingEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("app_id")
    private Long appId;

    @TableField("template_id")
    private Long templateId;

    @TableField("mapping_code")
    private String mappingCode;

    @TableField("mapping_name")
    private String mappingName;

    @TableField("status")
    private String status;

    @TableField(value = "mapping_definition", typeHandler = JsonbStringTypeHandler.class)
    private String mappingDefinition;

    @TableField("definition_checksum")
    private String definitionChecksum;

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

    public Long getTemplateId() {
        return templateId;
    }

    public void setTemplateId(Long templateId) {
        this.templateId = templateId;
    }

    public String getMappingCode() {
        return mappingCode;
    }

    public void setMappingCode(String mappingCode) {
        this.mappingCode = mappingCode;
    }

    public String getMappingName() {
        return mappingName;
    }

    public void setMappingName(String mappingName) {
        this.mappingName = mappingName;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getMappingDefinition() {
        return mappingDefinition;
    }

    public void setMappingDefinition(String mappingDefinition) {
        this.mappingDefinition = mappingDefinition;
    }

    public String getDefinitionChecksum() {
        return definitionChecksum;
    }

    public void setDefinitionChecksum(String definitionChecksum) {
        this.definitionChecksum = definitionChecksum;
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
