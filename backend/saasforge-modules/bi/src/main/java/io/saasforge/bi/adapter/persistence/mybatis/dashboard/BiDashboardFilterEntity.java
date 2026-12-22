package io.saasforge.bi.adapter.persistence.mybatis.dashboard;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "bi_dashboard_filter", autoResultMap = true)
public class BiDashboardFilterEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long appId;
    private Long dashboardVersionId;
    private String filterKey;
    private String label;
    private String valueType;
    private String filterOperator;
    private boolean required;
    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String defaultValuePayload;
    private int orderNo;
    private Instant createdAt;
    private Instant updatedAt;

    public Long getId() { return id; }
    public void setId(Long value) { this.id = value; }
    public Long getAppId() { return appId; }
    public void setAppId(Long value) { this.appId = value; }
    public Long getDashboardVersionId() { return dashboardVersionId; }
    public void setDashboardVersionId(Long value) { this.dashboardVersionId = value; }
    public String getFilterKey() { return filterKey; }
    public void setFilterKey(String value) { this.filterKey = value; }
    public String getLabel() { return label; }
    public void setLabel(String value) { this.label = value; }
    public String getValueType() { return valueType; }
    public void setValueType(String value) { this.valueType = value; }
    public String getFilterOperator() { return filterOperator; }
    public void setFilterOperator(String value) { this.filterOperator = value; }
    public boolean isRequired() { return required; }
    public void setRequired(boolean value) { this.required = value; }
    public String getDefaultValuePayload() { return defaultValuePayload; }
    public void setDefaultValuePayload(String value) { this.defaultValuePayload = value; }
    public int getOrderNo() { return orderNo; }
    public void setOrderNo(int value) { this.orderNo = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { this.createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { this.updatedAt = value; }
}
