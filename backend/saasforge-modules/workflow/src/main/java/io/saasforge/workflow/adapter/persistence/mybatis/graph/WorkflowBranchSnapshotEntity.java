package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "workflow_branch_snapshot", autoResultMap = true)
public class WorkflowBranchSnapshotEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("workflow_instance_id")
    private Long workflowInstanceId;

    @TableField("branch_activation_key")
    private String branchActivationKey;

    @TableField("source_node_run_id")
    private Long sourceNodeRunId;

    @TableField("source_node_key")
    private String sourceNodeKey;

    @TableField(value = "selected_edge_keys_payload", typeHandler = JsonbStringTypeHandler.class)
    private String selectedEdgeKeysPayload;

    @TableField(value = "selected_target_node_keys_payload", typeHandler = JsonbStringTypeHandler.class)
    private String selectedTargetNodeKeysPayload;

    @TableField("created_at")
    private Instant createdAt;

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

    public String getBranchActivationKey() {
        return branchActivationKey;
    }

    public void setBranchActivationKey(String branchActivationKey) {
        this.branchActivationKey = branchActivationKey;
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

    public String getSelectedEdgeKeysPayload() {
        return selectedEdgeKeysPayload;
    }

    public void setSelectedEdgeKeysPayload(String selectedEdgeKeysPayload) {
        this.selectedEdgeKeysPayload = selectedEdgeKeysPayload;
    }

    public String getSelectedTargetNodeKeysPayload() {
        return selectedTargetNodeKeysPayload;
    }

    public void setSelectedTargetNodeKeysPayload(String selectedTargetNodeKeysPayload) {
        this.selectedTargetNodeKeysPayload = selectedTargetNodeKeysPayload;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
