package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "workflow_approval_task", autoResultMap = true)
public class WorkflowApprovalTaskEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("tenant_id")
    private Long tenantId;

    @TableField("workflow_instance_id")
    private Long workflowInstanceId;

    @TableField("node_run_id")
    private Long nodeRunId;

    @TableField("attempt_id")
    private Long attemptId;

    @TableField("status")
    private String status;

    @TableField("policy_mode")
    private String policyMode;

    @TableField("required_approvals")
    private int requiredApprovals;

    @TableField(value = "candidate_keys_payload", typeHandler = JsonbStringTypeHandler.class)
    private String candidateKeysPayload;

    @TableField(value = "policy_payload", typeHandler = JsonbStringTypeHandler.class)
    private String policyPayload;

    @TableField(value = "assignee_policy_payload", typeHandler = JsonbStringTypeHandler.class)
    private String assigneePolicyPayload;

    @TableField(value = "decision_schema_payload", typeHandler = JsonbStringTypeHandler.class)
    private String decisionSchemaPayload;

    @TableField("deadline_at")
    private Instant deadlineAt;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("completed_at")
    private Instant completedAt;

    @TableField("updated_at")
    private Instant updatedAt;

    @TableField("version_no")
    private int versionNo;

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

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getPolicyMode() {
        return policyMode;
    }

    public void setPolicyMode(String policyMode) {
        this.policyMode = policyMode;
    }

    public int getRequiredApprovals() {
        return requiredApprovals;
    }

    public void setRequiredApprovals(int requiredApprovals) {
        this.requiredApprovals = requiredApprovals;
    }

    public String getCandidateKeysPayload() {
        return candidateKeysPayload;
    }

    public void setCandidateKeysPayload(String candidateKeysPayload) {
        this.candidateKeysPayload = candidateKeysPayload;
    }

    public String getPolicyPayload() {
        return policyPayload;
    }

    public void setPolicyPayload(String policyPayload) {
        this.policyPayload = policyPayload;
    }

    public String getAssigneePolicyPayload() {
        return assigneePolicyPayload;
    }

    public void setAssigneePolicyPayload(String assigneePolicyPayload) {
        this.assigneePolicyPayload = assigneePolicyPayload;
    }

    public String getDecisionSchemaPayload() {
        return decisionSchemaPayload;
    }

    public void setDecisionSchemaPayload(String decisionSchemaPayload) {
        this.decisionSchemaPayload = decisionSchemaPayload;
    }

    public Instant getDeadlineAt() {
        return deadlineAt;
    }

    public void setDeadlineAt(Instant deadlineAt) {
        this.deadlineAt = deadlineAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(int versionNo) {
        this.versionNo = versionNo;
    }
}
