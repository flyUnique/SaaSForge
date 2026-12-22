package io.saasforge.bi.adapter.persistence.mybatis.semantic;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "bi_dimension_version", autoResultMap = true)
public class BiDimensionVersionEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long appId;
    private Long dimensionId;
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
    private Long datasetId;
    private Long datasetVersionId;
    private String sourceColumn;
    private String valueType;
    private String semanticType;
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String timeGranularityPayload;
    private String analysisTimeZone;
    private String temporalSemantics;
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String allowedFilterOpsPayload;
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String formatPayload;
    private String defaultSort;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAppId() { return appId; }
    public void setAppId(Long appId) { this.appId = appId; }
    public Long getDimensionId() { return dimensionId; }
    public void setDimensionId(Long value) { this.dimensionId = value; }
    public int getRevisionNo() { return revisionNo; }
    public void setRevisionNo(int value) { this.revisionNo = value; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getContentDigest() { return contentDigest; }
    public void setContentDigest(String value) { this.contentDigest = value; }
    public String getValidationStatus() { return validationStatus; }
    public void setValidationStatus(String value) { this.validationStatus = value; }
    public String getValidatedDigest() { return validatedDigest; }
    public void setValidatedDigest(String value) { this.validatedDigest = value; }
    public String getValidationSummaryPayload() { return validationSummaryPayload; }
    public void setValidationSummaryPayload(String value) { this.validationSummaryPayload = value; }
    public Instant getValidatedAt() { return validatedAt; }
    public void setValidatedAt(Instant value) { this.validatedAt = value; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long value) { this.createdBy = value; }
    public String getUpdatedByType() { return updatedByType; }
    public void setUpdatedByType(String value) { this.updatedByType = value; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long value) { this.updatedBy = value; }
    public Long getPublishedBy() { return publishedBy; }
    public void setPublishedBy(Long value) { this.publishedBy = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { this.createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { this.updatedAt = value; }
    public Instant getPublishedAt() { return publishedAt; }
    public void setPublishedAt(Instant value) { this.publishedAt = value; }
    public long getVersionNo() { return versionNo; }
    public void setVersionNo(long value) { this.versionNo = value; }
    public Long getDatasetId() { return datasetId; }
    public void setDatasetId(Long value) { this.datasetId = value; }
    public Long getDatasetVersionId() { return datasetVersionId; }
    public void setDatasetVersionId(Long value) { this.datasetVersionId = value; }
    public String getSourceColumn() { return sourceColumn; }
    public void setSourceColumn(String value) { this.sourceColumn = value; }
    public String getValueType() { return valueType; }
    public void setValueType(String value) { this.valueType = value; }
    public String getSemanticType() { return semanticType; }
    public void setSemanticType(String value) { this.semanticType = value; }
    public String getTimeGranularityPayload() { return timeGranularityPayload; }
    public void setTimeGranularityPayload(String value) { this.timeGranularityPayload = value; }
    public String getAnalysisTimeZone() { return analysisTimeZone; }
    public void setAnalysisTimeZone(String value) { this.analysisTimeZone = value; }
    public String getTemporalSemantics() { return temporalSemantics; }
    public void setTemporalSemantics(String value) { this.temporalSemantics = value; }
    public String getAllowedFilterOpsPayload() { return allowedFilterOpsPayload; }
    public void setAllowedFilterOpsPayload(String value) { this.allowedFilterOpsPayload = value; }
    public String getFormatPayload() { return formatPayload; }
    public void setFormatPayload(String value) { this.formatPayload = value; }
    public String getDefaultSort() { return defaultSort; }
    public void setDefaultSort(String value) { this.defaultSort = value; }
}
