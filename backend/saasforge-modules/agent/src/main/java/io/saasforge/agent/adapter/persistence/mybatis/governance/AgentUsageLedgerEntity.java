package io.saasforge.agent.adapter.persistence.mybatis.governance;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.math.BigDecimal;
import java.time.Instant;

@TableName(value = "agent_usage_ledger", autoResultMap = true)
public class AgentUsageLedgerEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("run_id")
    Long runId;
    @TableField("execution_purpose")
    String executionPurpose;
    @TableField("reservation_id")
    Long reservationId;
    @TableField("run_step_id")
    Long runStepId;
    @TableField("tool_call_id")
    Long toolCallId;
    @TableField("capability_version_id")
    Long capabilityVersionId;
    @TableField("ai_invocation_id")
    Long aiInvocationId;
    @TableField("usage_code")
    String usageCode;
    @TableField("budget_unit")
    String budgetUnit;
    @TableField("amount")
    BigDecimal amount;
    @TableField("idempotency_key")
    String idempotencyKey;
    @TableField(value = "safe_metadata", typeHandler = JsonbStringTypeHandler.class)
    String safeMetadata;
    @TableField("occurred_at")
    Instant occurredAt;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
}
