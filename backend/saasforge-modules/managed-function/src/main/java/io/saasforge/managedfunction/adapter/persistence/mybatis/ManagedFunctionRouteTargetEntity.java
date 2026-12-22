package io.saasforge.managedfunction.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("managed_function_route_target")
public class ManagedFunctionRouteTargetEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("route_id")
    private Long routeId;

    @TableField("code")
    private String code;

    @TableField("platform")
    private String platform;

    @TableField("transport")
    private String transport;

    @TableField("invocation_mode")
    private String invocationMode;

    @TableField("weight")
    private int weight;

    @TableField("enabled")
    private boolean enabled;

    @TableField("control_plane_profile_code")
    private String controlPlaneProfileCode;

    @TableField("endpoint")
    private String endpoint;

    @TableField("region")
    private String region;

    @TableField("function_name")
    private String functionName;

    @TableField("qualifier")
    private String qualifier;

    @TableField("session_routing_type")
    private String sessionRoutingType;

    @TableField("session_routing_key_name")
    private String sessionRoutingKeyName;

    @TableField("timeout_ms")
    private long timeoutMs;

    @TableField("sort_no")
    private int sortNo;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getRouteId() {
        return routeId;
    }

    public void setRouteId(Long routeId) {
        this.routeId = routeId;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getPlatform() {
        return platform;
    }

    public void setPlatform(String platform) {
        this.platform = platform;
    }

    public String getTransport() {
        return transport;
    }

    public void setTransport(String transport) {
        this.transport = transport;
    }

    public String getInvocationMode() {
        return invocationMode;
    }

    public void setInvocationMode(String invocationMode) {
        this.invocationMode = invocationMode;
    }

    public int getWeight() {
        return weight;
    }

    public void setWeight(int weight) {
        this.weight = weight;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getControlPlaneProfileCode() {
        return controlPlaneProfileCode;
    }

    public void setControlPlaneProfileCode(String controlPlaneProfileCode) {
        this.controlPlaneProfileCode = controlPlaneProfileCode;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getRegion() {
        return region;
    }

    public void setRegion(String region) {
        this.region = region;
    }

    public String getFunctionName() {
        return functionName;
    }

    public void setFunctionName(String functionName) {
        this.functionName = functionName;
    }

    public String getQualifier() {
        return qualifier;
    }

    public void setQualifier(String qualifier) {
        this.qualifier = qualifier;
    }

    public String getSessionRoutingType() {
        return sessionRoutingType;
    }

    public void setSessionRoutingType(String sessionRoutingType) {
        this.sessionRoutingType = sessionRoutingType;
    }

    public String getSessionRoutingKeyName() {
        return sessionRoutingKeyName;
    }

    public void setSessionRoutingKeyName(String sessionRoutingKeyName) {
        this.sessionRoutingKeyName = sessionRoutingKeyName;
    }

    public long getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(long timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public int getSortNo() {
        return sortNo;
    }

    public void setSortNo(int sortNo) {
        this.sortNo = sortNo;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
