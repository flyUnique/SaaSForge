package io.saasforge.bi.adapter.persistence.mybatis.chart;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "bi_chart_version", autoResultMap = true)
public class BiChartVersionEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long appId;
    private Long chartId;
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
    private Long datasetVersionId;
    private String chartType;
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String sortPayload;
    private Integer topN;
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String stylePayload;

    public Long getId() { return id; }
    public void setId(Long value) { this.id = value; }
    public Long getAppId() { return appId; }
    public void setAppId(Long value) { this.appId = value; }
    public Long getChartId() { return chartId; }
    public void setChartId(Long value) { this.chartId = value; }
    public int getRevisionNo() { return revisionNo; }
    public void setRevisionNo(int value) { this.revisionNo = value; }
    public String getStatus() { return status; }
    public void setStatus(String value) { this.status = value; }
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
    public Long getDatasetVersionId() { return datasetVersionId; }
    public void setDatasetVersionId(Long value) { this.datasetVersionId = value; }
    public String getChartType() { return chartType; }
    public void setChartType(String value) { this.chartType = value; }
    public String getSortPayload() { return sortPayload; }
    public void setSortPayload(String value) { this.sortPayload = value; }
    public Integer getTopN() { return topN; }
    public void setTopN(Integer value) { this.topN = value; }
    public String getStylePayload() { return stylePayload; }
    public void setStylePayload(String value) { this.stylePayload = value; }
    @TableField(exist = false)
    private String childrenPayload;
    public String getChildrenPayload() { return childrenPayload; }
    public void setChildrenPayload(String value) { this.childrenPayload = value; }
}
