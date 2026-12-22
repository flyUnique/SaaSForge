package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "workflow_token", autoResultMap = true)
public class WorkflowTokenEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("workflow_instance_id")
    private Long workflowInstanceId;

    @TableField("token_key")
    private String tokenKey;

    @TableField("source_node_run_id")
    private Long sourceNodeRunId;

    @TableField("source_node_key")
    private String sourceNodeKey;

    @TableField("source_port")
    private String sourcePort;

    @TableField("target_node_key")
    private String targetNodeKey;

    @TableField("branch_group_key")
    private String branchGroupKey;

    @TableField("join_epoch")
    private Integer joinEpoch;

    @TableField("iteration_no")
    private int iterationNo;

    @TableField("iteration_path")
    private String iterationPath;

    @TableField("status")
    private String status;

    @TableField(value = "payload_refs", typeHandler = JsonbStringTypeHandler.class)
    private String payloadRefs;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("consumed_at")
    private Instant consumedAt;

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

    public String getTokenKey() {
        return tokenKey;
    }

    public void setTokenKey(String tokenKey) {
        this.tokenKey = tokenKey;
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

    public String getTargetNodeKey() {
        return targetNodeKey;
    }

    public void setTargetNodeKey(String targetNodeKey) {
        this.targetNodeKey = targetNodeKey;
    }

    public String getBranchGroupKey() {
        return branchGroupKey;
    }

    public void setBranchGroupKey(String branchGroupKey) {
        this.branchGroupKey = branchGroupKey;
    }

    public Integer getJoinEpoch() {
        return joinEpoch;
    }

    public void setJoinEpoch(Integer joinEpoch) {
        this.joinEpoch = joinEpoch;
    }

    public int getIterationNo() {
        return iterationNo;
    }

    public void setIterationNo(int iterationNo) {
        this.iterationNo = iterationNo;
    }

    public String getIterationPath() {
        return iterationPath;
    }

    public void setIterationPath(String iterationPath) {
        this.iterationPath = iterationPath;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getPayloadRefs() {
        return payloadRefs;
    }

    public void setPayloadRefs(String payloadRefs) {
        this.payloadRefs = payloadRefs;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getConsumedAt() {
        return consumedAt;
    }

    public void setConsumedAt(Instant consumedAt) {
        this.consumedAt = consumedAt;
    }
}
