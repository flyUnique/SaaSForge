package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "agent_run_event", autoResultMap = true)
public class AgentRunEventEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("run_id")
    Long runId;
    @TableField("sequence_no")
    Long sequenceNo;
    @TableField("event_type")
    String eventType;
    @TableField("run_step_id")
    Long runStepId;
    @TableField("tool_call_id")
    Long toolCallId;
    @TableField("approval_id")
    Long approvalId;
    @TableField(value = "safe_payload", typeHandler = JsonbStringTypeHandler.class)
    String safePayload;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
}
