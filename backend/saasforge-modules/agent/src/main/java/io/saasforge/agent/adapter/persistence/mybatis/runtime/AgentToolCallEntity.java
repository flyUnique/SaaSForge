package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "agent_tool_call", autoResultMap = true)
public class AgentToolCallEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("run_id")
    Long runId;

    @TableField("sdk_tool_call_id")
    String sdkToolCallId;

    @TableField("run_step_id")
    Long runStepId;
    @TableField("capability_version_id")
    Long capabilityVersionId;
    @TableField("capability_code")
    String capabilityCode;
    @TableField("capability_version")
    Integer capabilityVersion;
    @TableField("arguments_payload")
    String argumentsPayload;
    @TableField("arguments_digest")
    String argumentsDigest;
    @TableField("arguments_retention_expires_at")
    Instant argumentsRetentionExpiresAt;
    @TableField("arguments_redacted_at")
    Instant argumentsRedactedAt;
    @TableField("result_payload")
    String resultPayload;
    @TableField("result_digest")
    String resultDigest;
    @TableField("result_retention_expires_at")
    Instant resultRetentionExpiresAt;
    @TableField("result_redacted_at")
    Instant resultRedactedAt;
    @TableField("attempt_output_digest")
    String attemptOutputDigest;
    @TableField("attempt_output_error_code")
    String attemptOutputErrorCode;
    @TableField(value = "safe_result_summary", typeHandler = JsonbStringTypeHandler.class)
    String safeResultSummary;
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
    @TableField("risk_level")
    String riskLevel;
    @TableField("minimum_approval_mode")
    String minimumApprovalMode;
    @TableField("approval_id")
    Long approvalId;
    @TableField("idempotency_key")
    String idempotencyKey;
    @TableField("external_receipt_ref")
    String externalReceiptRef;
    @TableField("status")
    String status;
    @TableField("started_at")
    Instant startedAt;
    @TableField("finished_at")
    Instant finishedAt;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
