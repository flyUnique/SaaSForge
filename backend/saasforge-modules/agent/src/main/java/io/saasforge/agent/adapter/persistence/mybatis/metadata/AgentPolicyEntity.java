package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("agent_policy")
public class AgentPolicyEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("app_id")
    Long appId;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("policy_scope")
    String policyScope;
    @TableField("scope_ref_id")
    Long scopeRefId;
    @TableField("policy_code")
    String policyCode;
    @TableField("policy_version")
    Integer policyVersion;
    @TableField("status")
    String status;
    @TableField("execution_enabled")
    Boolean executionEnabled;
    @TableField("minimum_risk_level")
    String minimumRiskLevel;
    @TableField("minimum_approval_mode")
    String minimumApprovalMode;
    @TableField("max_model_turns")
    Integer maxModelTurns;
    @TableField("max_tool_calls")
    Integer maxToolCalls;
    @TableField("max_write_actions")
    Integer maxWriteActions;
    @TableField("max_wall_clock_millis")
    Long maxWallClockMillis;
    @TableField("max_input_tokens")
    Long maxInputTokens;
    @TableField("max_output_tokens")
    Long maxOutputTokens;
    @TableField("max_output_bytes")
    Long maxOutputBytes;
    @TableField("content_hash")
    String contentHash;
    @TableField("created_by")
    Long createdBy;
    @TableField("activated_by")
    Long activatedBy;
    @TableField("activated_at")
    Instant activatedAt;
    @TableField("retired_by")
    Long retiredBy;
    @TableField("retired_at")
    Instant retiredAt;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
