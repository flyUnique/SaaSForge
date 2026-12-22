package io.saasforge.bi.adapter.persistence.mybatis.dashboard;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("bi_dashboard")
public class BiDashboardEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long appId;
    private String dashboardCode;
    private String dashboardName;
    private String description;
    private Long currentPublishedVersionId;
    private boolean enabled;
    private boolean isDefault;
    private int displayOrder;
    private Long createdBy;
    private Long updatedBy;
    private Instant createdAt;
    private Instant updatedAt;
    private long versionNo;

    public Long getId() { return id; }
    public void setId(Long value) { this.id = value; }
    public Long getAppId() { return appId; }
    public void setAppId(Long value) { this.appId = value; }
    public String getDashboardCode() { return dashboardCode; }
    public void setDashboardCode(String value) { this.dashboardCode = value; }
    public String getDashboardName() { return dashboardName; }
    public void setDashboardName(String value) { this.dashboardName = value; }
    public String getDescription() { return description; }
    public void setDescription(String value) { this.description = value; }
    public Long getCurrentPublishedVersionId() { return currentPublishedVersionId; }
    public void setCurrentPublishedVersionId(Long value) { this.currentPublishedVersionId = value; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean value) { this.enabled = value; }
    public boolean isDefault() { return isDefault; }
    public void setDefault(boolean value) { this.isDefault = value; }
    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int value) { this.displayOrder = value; }
    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long value) { this.createdBy = value; }
    public Long getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(Long value) { this.updatedBy = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { this.createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { this.updatedAt = value; }
    public long getVersionNo() { return versionNo; }
    public void setVersionNo(long value) { this.versionNo = value; }
}
