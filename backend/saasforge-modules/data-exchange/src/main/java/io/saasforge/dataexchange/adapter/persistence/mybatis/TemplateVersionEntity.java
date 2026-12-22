package io.saasforge.dataexchange.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

@TableName(value = "exchange_template_version", autoResultMap = true)
public class TemplateVersionEntity extends AbstractVersionEntity {

    @TableField("template_id")
    private Long templateId;

    @TableField("processing_mode")
    private String processingMode;

    @TableField("template_file_code")
    private String templateFileCode;

    @TableField("query_version_id")
    private Long queryVersionId;

    @TableField("import_handler_code")
    private String importHandlerCode;

    @TableField("import_commit_mode")
    private String importCommitMode;

    @TableField("import_execution_mode")
    private String importExecutionMode;

    @TableField(value = "definition", typeHandler = JsonbStringTypeHandler.class)
    private String definitionJson;

    @TableField("max_rows")
    private int maxRows;

    @TableField("timeout_seconds")
    private int timeoutSeconds;

    public Long getTemplateId() {
        return templateId;
    }

    public void setTemplateId(Long templateId) {
        this.templateId = templateId;
    }

    public String getProcessingMode() {
        return processingMode;
    }

    public void setProcessingMode(String processingMode) {
        this.processingMode = processingMode;
    }

    public String getTemplateFileCode() {
        return templateFileCode;
    }

    public void setTemplateFileCode(String templateFileCode) {
        this.templateFileCode = templateFileCode;
    }

    public Long getQueryVersionId() {
        return queryVersionId;
    }

    public void setQueryVersionId(Long queryVersionId) {
        this.queryVersionId = queryVersionId;
    }

    public String getImportHandlerCode() {
        return importHandlerCode;
    }

    public void setImportHandlerCode(String importHandlerCode) {
        this.importHandlerCode = importHandlerCode;
    }

    public String getImportCommitMode() {
        return importCommitMode;
    }

    public void setImportCommitMode(String importCommitMode) {
        this.importCommitMode = importCommitMode;
    }

    public String getImportExecutionMode() {
        return importExecutionMode;
    }

    public void setImportExecutionMode(String importExecutionMode) {
        this.importExecutionMode = importExecutionMode;
    }

    public String getDefinitionJson() {
        return definitionJson;
    }

    public void setDefinitionJson(String definitionJson) {
        this.definitionJson = definitionJson;
    }

    public int getMaxRows() {
        return maxRows;
    }

    public void setMaxRows(int maxRows) {
        this.maxRows = maxRows;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }
}
