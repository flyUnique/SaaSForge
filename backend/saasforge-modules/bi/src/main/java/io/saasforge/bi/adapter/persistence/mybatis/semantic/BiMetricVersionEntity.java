package io.saasforge.bi.adapter.persistence.mybatis.semantic;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "bi_metric_version", autoResultMap = true)
public class BiMetricVersionEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long appId;
    private Long metricId;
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
    private String aggregation;
    private String resultType;
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String formatPayload;
    private String emptyValuePolicy;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getAppId() { return appId; }
    public void setAppId(Long appId) { this.appId = appId; }
    public Long getMetricId() { return metricId; }
    public void setMetricId(Long value) { this.metricId = value; }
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
    public String getAggregation() { return aggregation; }
    public void setAggregation(String value) { this.aggregation = value; }
    public String getResultType() { return resultType; }
    public void setResultType(String value) { this.resultType = value; }
    public String getFormatPayload() { return formatPayload; }
    public void setFormatPayload(String value) { this.formatPayload = value; }
    public String getEmptyValuePolicy() { return emptyValuePolicy; }
    public void setEmptyValuePolicy(String value) { this.emptyValuePolicy = value; }
}
