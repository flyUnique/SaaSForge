package io.saasforge.bi.adapter.persistence.mybatis.dashboard;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "bi_dashboard_version", autoResultMap = true)
public class BiDashboardVersionEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long appId;
    private Long dashboardId;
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
    private String title;
    private String subtitle;
    private String description;
    private String viewPermissionCode;
    private String rendererType;
    private String rendererKey;
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String rendererConfigPayload;
    private int gridColumns;
    private int rowHeight;
    private int gridGap;

    public Long getId() { return id; }
    public void setId(Long value) { this.id = value; }
    public Long getAppId() { return appId; }
    public void setAppId(Long value) { this.appId = value; }
    public Long getDashboardId() { return dashboardId; }
    public void setDashboardId(Long value) { this.dashboardId = value; }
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
    public String getTitle() { return title; }
    public void setTitle(String value) { this.title = value; }
    public String getSubtitle() { return subtitle; }
    public void setSubtitle(String value) { this.subtitle = value; }
    public String getDescription() { return description; }
    public void setDescription(String value) { this.description = value; }
    public String getViewPermissionCode() { return viewPermissionCode; }
    public void setViewPermissionCode(String value) { this.viewPermissionCode = value; }
    public String getRendererType() { return rendererType; }
    public void setRendererType(String value) { this.rendererType = value; }
    public String getRendererKey() { return rendererKey; }
    public void setRendererKey(String value) { this.rendererKey = value; }
    public String getRendererConfigPayload() { return rendererConfigPayload; }
    public void setRendererConfigPayload(String value) { this.rendererConfigPayload = value; }
    public int getGridColumns() { return gridColumns; }
    public void setGridColumns(int value) { this.gridColumns = value; }
    public int getRowHeight() { return rowHeight; }
    public void setRowHeight(int value) { this.rowHeight = value; }
    public int getGridGap() { return gridGap; }
    public void setGridGap(int value) { this.gridGap = value; }
    @TableField(exist = false)
    private String childrenPayload;
    public String getChildrenPayload() { return childrenPayload; }
    public void setChildrenPayload(String value) { this.childrenPayload = value; }
}
