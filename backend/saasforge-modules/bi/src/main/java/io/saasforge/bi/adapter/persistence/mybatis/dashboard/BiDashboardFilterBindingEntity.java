package io.saasforge.bi.adapter.persistence.mybatis.dashboard;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("bi_dashboard_filter_binding")
public class BiDashboardFilterBindingEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long appId;
    private Long dashboardVersionId;
    private Long dashboardFilterId;
    private Long dashboardWidgetId;
    private Long chartVersionId;
    private Long datasetVersionId;
    private Long dimensionVersionId;
    private String queryParameterName;
    private Instant createdAt;
    private Instant updatedAt;

    public Long getId() { return id; }
    public void setId(Long value) { this.id = value; }
    public Long getAppId() { return appId; }
    public void setAppId(Long value) { this.appId = value; }
    public Long getDashboardVersionId() { return dashboardVersionId; }
    public void setDashboardVersionId(Long value) { this.dashboardVersionId = value; }
    public Long getDashboardFilterId() { return dashboardFilterId; }
    public void setDashboardFilterId(Long value) { this.dashboardFilterId = value; }
    public Long getDashboardWidgetId() { return dashboardWidgetId; }
    public void setDashboardWidgetId(Long value) { this.dashboardWidgetId = value; }
    public Long getChartVersionId() { return chartVersionId; }
    public void setChartVersionId(Long value) { this.chartVersionId = value; }
    public Long getDatasetVersionId() { return datasetVersionId; }
    public void setDatasetVersionId(Long value) { this.datasetVersionId = value; }
    public Long getDimensionVersionId() { return dimensionVersionId; }
    public void setDimensionVersionId(Long value) { this.dimensionVersionId = value; }
    public String getQueryParameterName() { return queryParameterName; }
    public void setQueryParameterName(String value) { this.queryParameterName = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { this.createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { this.updatedAt = value; }
}
