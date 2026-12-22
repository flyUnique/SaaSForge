package io.saasforge.agent.adapter.persistence.mybatis.governance;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("agent_approval_decision")
public class AgentApprovalDecisionEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("approval_id")
    Long approvalId;
    @TableField("decision_event_id")
    String decisionEventId;
    @TableField("slot_no")
    Integer slotNo;
    @TableField("decision")
    String decision;
    @TableField("decided_by_type")
    String decidedByType;
    @TableField("decided_by_id")
    Long decidedById;
    @TableField("decision_digest")
    String decisionDigest;
    @TableField("safe_reason")
    String safeReason;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
}
