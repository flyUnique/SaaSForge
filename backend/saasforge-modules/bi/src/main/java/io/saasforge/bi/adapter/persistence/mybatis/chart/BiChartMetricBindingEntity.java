package io.saasforge.bi.adapter.persistence.mybatis.chart;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("bi_chart_metric_binding")
public class BiChartMetricBindingEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long appId;
    private Long chartVersionId;
    private Long datasetVersionId;
    private Long metricVersionId;
    private String bindingRole;
    private int orderNo;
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
    public Long getMetricVersionId() { return metricVersionId; }
    public void setMetricVersionId(Long value) { this.metricVersionId = value; }
    public String getBindingRole() { return bindingRole; }
    public void setBindingRole(String value) { this.bindingRole = value; }
    public int getOrderNo() { return orderNo; }
    public void setOrderNo(int value) { this.orderNo = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { this.createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { this.updatedAt = value; }
}
