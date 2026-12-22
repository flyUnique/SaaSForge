package io.saasforge.agent.adapter.persistence.mybatis.governance;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "agent_approval", autoResultMap = true)
public class AgentApprovalEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("run_id")
    Long runId;
    @TableField("run_step_id")
    Long runStepId;
    @TableField("tool_call_id")
    Long toolCallId;
    @TableField("approval_mode")
    String approvalMode;
    @TableField("status")
    String status;
    @TableField("risk_level")
    String riskLevel;
    @TableField("required_decisions")
    Integer requiredDecisions;
    @TableField("accepted_decisions")
    Integer acceptedDecisions;
    @TableField("frozen_arguments_payload")
    String frozenArgumentsPayload;
    @TableField("frozen_arguments_digest")
    String frozenArgumentsDigest;
    @TableField("frozen_arguments_retention_expires_at")
    Instant frozenArgumentsRetentionExpiresAt;
    @TableField("frozen_arguments_redacted_at")
    Instant frozenArgumentsRedactedAt;
    @TableField("resource_type")
    String resourceType;
    @TableField("resource_id")
    String resourceId;
    @TableField("resource_version")
    String resourceVersion;
    @TableField("resource_digest")
    String resourceDigest;
    @TableField("precondition_digest")
    String preconditionDigest;
    @TableField(value = "policy_payload", typeHandler = JsonbStringTypeHandler.class)
    String policyPayload;
    @TableField("reason_code")
    String reasonCode;
    @TableField("safe_reason")
    String safeReason;
    @TableField("expires_at")
    Instant expiresAt;
    @TableField("decided_at")
    Instant decidedAt;
    @TableField("consumed_at")
    Instant consumedAt;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
    @TableField(exist = false)
    Long asyncJobId;
}
