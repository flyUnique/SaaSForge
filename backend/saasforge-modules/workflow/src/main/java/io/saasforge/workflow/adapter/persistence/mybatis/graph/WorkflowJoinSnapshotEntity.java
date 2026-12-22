package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "workflow_join_snapshot", autoResultMap = true)
public class WorkflowJoinSnapshotEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("workflow_instance_id")
    private Long workflowInstanceId;

    @TableField("join_node_key")
    private String joinNodeKey;

    @TableField("join_activation_key")
    private String joinActivationKey;

    @TableField("join_mode")
    private String joinMode;

    @TableField("required_arrivals")
    private int requiredArrivals;

    @TableField(value = "expected_edge_keys_payload", typeHandler = JsonbStringTypeHandler.class)
    private String expectedEdgeKeysPayload;

    @TableField("frozen_at")
    private Instant frozenAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTenantId() {
        return tenantId;
    }

    public void setTenantId(Long tenantId) {
        this.tenantId = tenantId;
    }

    public Long getWorkflowInstanceId() {
        return workflowInstanceId;
    }

    public void setWorkflowInstanceId(Long workflowInstanceId) {
        this.workflowInstanceId = workflowInstanceId;
    }

    public String getJoinNodeKey() {
        return joinNodeKey;
    }

    public void setJoinNodeKey(String joinNodeKey) {
        this.joinNodeKey = joinNodeKey;
    }

    public String getJoinActivationKey() {
        return joinActivationKey;
    }

    public void setJoinActivationKey(String joinActivationKey) {
        this.joinActivationKey = joinActivationKey;
    }

    public String getJoinMode() {
        return joinMode;
    }

    public void setJoinMode(String joinMode) {
        this.joinMode = joinMode;
    }

    public int getRequiredArrivals() {
        return requiredArrivals;
    }

    public void setRequiredArrivals(int requiredArrivals) {
        this.requiredArrivals = requiredArrivals;
    }

    public String getExpectedEdgeKeysPayload() {
        return expectedEdgeKeysPayload;
    }

    public void setExpectedEdgeKeysPayload(String expectedEdgeKeysPayload) {
        this.expectedEdgeKeysPayload = expectedEdgeKeysPayload;
    }

    public Instant getFrozenAt() {
        return frozenAt;
    }

    public void setFrozenAt(Instant frozenAt) {
        this.frozenAt = frozenAt;
    }
}
