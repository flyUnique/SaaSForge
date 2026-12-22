package io.saasforge.bi.adapter.persistence.mybatis.chart;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("bi_chart_dimension_binding")
public class BiChartDimensionBindingEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long appId;
    private Long chartVersionId;
    private Long datasetVersionId;
    private Long dimensionVersionId;
    private String bindingRole;
    private int orderNo;
    private String timeGranularity;
    private Instant createdAt;
    private Instant updatedAt;

    public Long getId() { return id; }
    public void setId(Long value) { this.id = value; }
    public Long getAppId() { return appId; }
    public void setAppId(Long value) { this.appId = value; }
    public Long getChartVersionId() { return chartVersionId; }
    public void setChartVersionId(Long value) { this.chartVersionId = value; }
    public Long getDatasetVersionId() { return datasetVersionId; }
    public void setDatasetVersionId(Long value) { this.datasetVersionId = value; }
    public Long getDimensionVersionId() { return dimensionVersionId; }
    public void setDimensionVersionId(Long value) { this.dimensionVersionId = value; }
    public String getBindingRole() { return bindingRole; }
    public void setBindingRole(String value) { this.bindingRole = value; }
    public int getOrderNo() { return orderNo; }
    public void setOrderNo(int value) { this.orderNo = value; }
    public String getTimeGranularity() { return timeGranularity; }
    public void setTimeGranularity(String value) { this.timeGranularity = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { this.createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { this.updatedAt = value; }
}
