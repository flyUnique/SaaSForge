package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;

import java.time.Instant;

@TableName(value = "agent_run_step", autoResultMap = true)
public class AgentRunStepEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("run_id")
    Long runId;
    @TableField("step_no")
    Integer stepNo;
    @TableField("step_type")
    String stepType;
    @TableField("status")
    String status;
    @TableField("idempotency_key")
    String idempotencyKey;
    @TableField("input_ref")
    String inputRef;
    @TableField("input_digest")
    String inputDigest;
    @TableField("output_ref")
    String outputRef;
    @TableField("output_digest")
    String outputDigest;
    @TableField(value = "safe_summary", typeHandler = JsonbStringTypeHandler.class)
    String safeSummary;
    @TableField("started_at")
    Instant startedAt;
    @TableField("finished_at")
    Instant finishedAt;
    @TableField("terminal_reason_code")
    String terminalReasonCode;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
