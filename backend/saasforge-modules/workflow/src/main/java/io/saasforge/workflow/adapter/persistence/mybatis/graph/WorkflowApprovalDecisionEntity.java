package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "workflow_approval_decision", autoResultMap = true)
public class WorkflowApprovalDecisionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("workflow_instance_id")
    private Long workflowInstanceId;

    @TableField("approval_task_id")
    private Long approvalTaskId;

    @TableField("node_run_id")
    private Long nodeRunId;

    @TableField("attempt_id")
    private Long attemptId;

    @TableField("decider_type")
    private String deciderType;

    @TableField("decider_id")
    private String deciderId;

    @TableField("decision")
    private String decision;

    @TableField(value = "output_refs_payload", typeHandler = JsonbStringTypeHandler.class)
    private String outputRefsPayload;

    @TableField(value = "selected_ports_payload", typeHandler = JsonbStringTypeHandler.class)
    private String selectedPortsPayload;

    @TableField("decided_at")
    private Instant decidedAt;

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

    public Long getApprovalTaskId() {
        return approvalTaskId;
    }

    public void setApprovalTaskId(Long approvalTaskId) {
        this.approvalTaskId = approvalTaskId;
    }

    public Long getNodeRunId() {
        return nodeRunId;
    }

    public void setNodeRunId(Long nodeRunId) {
        this.nodeRunId = nodeRunId;
    }

    public Long getAttemptId() {
        return attemptId;
    }

    public void setAttemptId(Long attemptId) {
        this.attemptId = attemptId;
    }

    public String getDeciderType() {
        return deciderType;
    }

    public void setDeciderType(String deciderType) {
        this.deciderType = deciderType;
    }

    public String getDeciderId() {
        return deciderId;
    }

    public void setDeciderId(String deciderId) {
        this.deciderId = deciderId;
    }

    public String getDecision() {
        return decision;
    }

    public void setDecision(String decision) {
        this.decision = decision;
    }

    public String getOutputRefsPayload() {
        return outputRefsPayload;
    }

    public void setOutputRefsPayload(String outputRefsPayload) {
        this.outputRefsPayload = outputRefsPayload;
    }

    public String getSelectedPortsPayload() {
        return selectedPortsPayload;
    }

    public void setSelectedPortsPayload(String selectedPortsPayload) {
        this.selectedPortsPayload = selectedPortsPayload;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    public void setDecidedAt(Instant decidedAt) {
        this.decidedAt = decidedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
