package io.saasforge.bi.adapter.persistence.mybatis.dataset;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "bi_dataset_version", autoResultMap = true)
public class BiDatasetVersionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long appId;
    private Long datasetId;
    private int revisionNo;
    private String status;
    private String contentDigest;
    private String validationStatus;
    private String validatedDigest;
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String validationSummaryPayload;
    private Instant validatedAt;
    private Long createdBy;
    private String updatedByType;
    private Long updatedBy;
    private Long publishedBy;
    private Instant createdAt;
    private Instant updatedAt;
    private Instant publishedAt;
    private long versionNo;
    private Long exchangeQueryId;
    private Long exchangeQueryVersionId;
    private String exchangeQueryDigest;
    private Long exchangeDataSourceId;
    private Long exchangeDataSourceVersionId;
    private String exchangeDataSourceDigest;
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String parameterSchemaSnapshot;
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String outputSchemaSnapshot;
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String parameterBindingPayload;
    private String dataScopeResourceCode;
    private String dataScopeEnforcement;
    private String querySecurityScopeContractDigest;
    private int maxRows;
    private int queryTimeoutSeconds;
    private int cacheTtlSeconds;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAppId() { return appId; }
    public void setAppId(Long appId) { this.appId = appId; }
    public Long getDatasetId() { return datasetId; }
    public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
    public int getRevisionNo() { return revisionNo; }
    public void setRevisionNo(int revisionNo) { this.revisionNo = revisionNo; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getContentDigest() { return contentDigest; }
    public void setContentDigest(String contentDigest) { this.contentDigest = contentDigest; }
    public String getValidationStatus() { return validationStatus; }
    public void setValidationStatus(String validationStatus) { this.validationStatus = validationStatus; }
    public String getValidatedDigest() { return validatedDigest; }
    public void setValidatedDigest(String validatedDigest) { this.validatedDigest = validatedDigest; }
    public String getValidationSummaryPayload() { return validationSummaryPayload; }
    public void setValidationSummaryPayload(String value) { this.validationSummaryPayload = value; }
    public Instant getValidatedAt() { return validatedAt; }
    public void setValidatedAt(Instant validatedAt) { this.validatedAt = validatedAt; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }
    public String getUpdatedByType() { return updatedByType; }
    public void setUpdatedByType(String value) { this.updatedByType = value; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long value) { this.updatedBy = value; }
    public Long getPublishedBy() { return publishedBy; }
    public void setPublishedBy(Long publishedBy) { this.publishedBy = publishedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public Instant getPublishedAt() { return publishedAt; }
    public void setPublishedAt(Instant publishedAt) { this.publishedAt = publishedAt; }
    public long getVersionNo() { return versionNo; }
    public void setVersionNo(long versionNo) { this.versionNo = versionNo; }
    public Long getExchangeQueryId() { return exchangeQueryId; }
    public void setExchangeQueryId(Long value) { this.exchangeQueryId = value; }
    public Long getExchangeQueryVersionId() { return exchangeQueryVersionId; }
    public void setExchangeQueryVersionId(Long value) { this.exchangeQueryVersionId = value; }
    public String getExchangeQueryDigest() { return exchangeQueryDigest; }
    public void setExchangeQueryDigest(String value) { this.exchangeQueryDigest = value; }
    public Long getExchangeDataSourceId() { return exchangeDataSourceId; }
    public void setExchangeDataSourceId(Long value) { this.exchangeDataSourceId = value; }
    public Long getExchangeDataSourceVersionId() { return exchangeDataSourceVersionId; }
    public void setExchangeDataSourceVersionId(Long value) { this.exchangeDataSourceVersionId = value; }
    public String getExchangeDataSourceDigest() { return exchangeDataSourceDigest; }
    public void setExchangeDataSourceDigest(String value) { this.exchangeDataSourceDigest = value; }
    public String getParameterSchemaSnapshot() { return parameterSchemaSnapshot; }
    public void setParameterSchemaSnapshot(String value) { this.parameterSchemaSnapshot = value; }
    public String getOutputSchemaSnapshot() { return outputSchemaSnapshot; }
    public void setOutputSchemaSnapshot(String value) { this.outputSchemaSnapshot = value; }
    public String getParameterBindingPayload() { return parameterBindingPayload; }
    public void setParameterBindingPayload(String value) { this.parameterBindingPayload = value; }
    public String getDataScopeResourceCode() { return dataScopeResourceCode; }
    public void setDataScopeResourceCode(String value) { this.dataScopeResourceCode = value; }
    public String getDataScopeEnforcement() { return dataScopeEnforcement; }
    public void setDataScopeEnforcement(String value) { this.dataScopeEnforcement = value; }
    public String getQuerySecurityScopeContractDigest() { return querySecurityScopeContractDigest; }
    public void setQuerySecurityScopeContractDigest(String value) { this.querySecurityScopeContractDigest = value; }
    public int getMaxRows() { return maxRows; }
    public void setMaxRows(int maxRows) { this.maxRows = maxRows; }
    public int getQueryTimeoutSeconds() { return queryTimeoutSeconds; }
    public void setQueryTimeoutSeconds(int value) { this.queryTimeoutSeconds = value; }
    public int getCacheTtlSeconds() { return cacheTtlSeconds; }
    public void setCacheTtlSeconds(int value) { this.cacheTtlSeconds = value; }
}
