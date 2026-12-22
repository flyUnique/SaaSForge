package io.saasforge.agent.adapter.persistence.mybatis.governance;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.Instant;

@TableName("agent_budget_reservation")
public class AgentBudgetReservationEntity {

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
    @TableField("reservation_scope")
    String reservationScope;
    @TableField("budget_code")
    String budgetCode;
    @TableField("budget_unit")
    String budgetUnit;
    @TableField("reserved_amount")
    BigDecimal reservedAmount;
    @TableField("consumed_amount")
    BigDecimal consumedAmount;
    @TableField("reservation_group_key")
    String reservationGroupKey;
    @TableField("idempotency_key")
    String idempotencyKey;
    @TableField("status")
    String status;
    @TableField("settled_at")
    Instant settledAt;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
