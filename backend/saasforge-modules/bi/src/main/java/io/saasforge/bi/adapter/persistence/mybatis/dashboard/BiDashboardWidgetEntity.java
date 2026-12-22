package io.saasforge.bi.adapter.persistence.mybatis.dashboard;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("bi_dashboard_widget")
public class BiDashboardWidgetEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private Long appId;
    private Long dashboardVersionId;
    private String widgetKey;
    private Long chartVersionId;
    private int x;
    private int y;
    private int w;
    private int h;
    private int minW;
    private int minH;
    private String titleOverride;
    private boolean visible;
    private Integer refreshSeconds;
    private int orderNo;
    private Instant createdAt;
    private Instant updatedAt;

    public Long getId() { return id; }
    public void setId(Long value) { this.id = value; }
    public Long getAppId() { return appId; }
    public void setAppId(Long value) { this.appId = value; }
    public Long getDashboardVersionId() { return dashboardVersionId; }
    public void setDashboardVersionId(Long value) { this.dashboardVersionId = value; }
    public String getWidgetKey() { return widgetKey; }
    public void setWidgetKey(String value) { this.widgetKey = value; }
    public Long getChartVersionId() { return chartVersionId; }
    public void setChartVersionId(Long value) { this.chartVersionId = value; }
    public int getX() { return x; }
    public void setX(int value) { this.x = value; }
    public int getY() { return y; }
    public void setY(int value) { this.y = value; }
    public int getW() { return w; }
    public void setW(int value) { this.w = value; }
    public int getH() { return h; }
    public void setH(int value) { this.h = value; }
    public int getMinW() { return minW; }
    public void setMinW(int value) { this.minW = value; }
    public int getMinH() { return minH; }
    public void setMinH(int value) { this.minH = value; }
    public String getTitleOverride() { return titleOverride; }
    public void setTitleOverride(String value) { this.titleOverride = value; }
    public boolean isVisible() { return visible; }
    public void setVisible(boolean value) { this.visible = value; }
    public Integer getRefreshSeconds() { return refreshSeconds; }
    public void setRefreshSeconds(Integer value) { this.refreshSeconds = value; }
    public int getOrderNo() { return orderNo; }
    public void setOrderNo(int value) { this.orderNo = value; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant value) { this.createdAt = value; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant value) { this.updatedAt = value; }
}
