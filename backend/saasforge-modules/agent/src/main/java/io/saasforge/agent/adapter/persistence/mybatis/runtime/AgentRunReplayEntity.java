package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("agent_run_replay")
public class AgentRunReplayEntity {
    @TableId(value = "id", type = IdType.ASSIGN_ID) Long id;
    @TableField("source_app_id") Long sourceAppId;
    @TableField("tenant_id") Long tenantId;
    @TableField("source_run_id") Long sourceRunId;
    @TableField("replay_run_id") Long replayRunId;
    @TableField("replay_mode") String replayMode;
    @TableField("idempotency_key") String idempotencyKey;
    @TableField("requested_by_type") String requestedByType;
    @TableField("requested_by_id") Long requestedById;
    @TableField("created_at") Instant createdAt;
}
