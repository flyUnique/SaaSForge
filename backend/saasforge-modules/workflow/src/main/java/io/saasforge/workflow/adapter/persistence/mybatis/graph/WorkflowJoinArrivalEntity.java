package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "workflow_join_arrival", autoResultMap = true)
public class WorkflowJoinArrivalEntity {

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

    @TableField("edge_key")
    private String edgeKey;

    @TableField("source_node_run_id")
    private Long sourceNodeRunId;

    @TableField("source_node_key")
    private String sourceNodeKey;

    @TableField("source_port")
    private String sourcePort;

    @TableField("token_key")
    private String tokenKey;

    @TableField(value = "payload_refs", typeHandler = JsonbStringTypeHandler.class)
    private String payloadRefs;

    @TableField("arrived_at")
    private Instant arrivedAt;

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

    public String getEdgeKey() {
        return edgeKey;
    }

    public void setEdgeKey(String edgeKey) {
        this.edgeKey = edgeKey;
    }

    public Long getSourceNodeRunId() {
        return sourceNodeRunId;
    }

    public void setSourceNodeRunId(Long sourceNodeRunId) {
        this.sourceNodeRunId = sourceNodeRunId;
    }

    public String getSourceNodeKey() {
        return sourceNodeKey;
    }

    public void setSourceNodeKey(String sourceNodeKey) {
        this.sourceNodeKey = sourceNodeKey;
    }

    public String getSourcePort() {
        return sourcePort;
    }

    public void setSourcePort(String sourcePort) {
        this.sourcePort = sourcePort;
    }

    public String getTokenKey() {
        return tokenKey;
    }

    public void setTokenKey(String tokenKey) {
        this.tokenKey = tokenKey;
    }

    public String getPayloadRefs() {
        return payloadRefs;
    }

    public void setPayloadRefs(String payloadRefs) {
        this.payloadRefs = payloadRefs;
    }

    public Instant getArrivedAt() {
        return arrivedAt;
    }

    public void setArrivedAt(Instant arrivedAt) {
        this.arrivedAt = arrivedAt;
    }
}
