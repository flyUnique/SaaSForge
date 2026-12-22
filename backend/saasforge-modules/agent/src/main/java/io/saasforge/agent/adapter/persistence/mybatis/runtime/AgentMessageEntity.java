package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("agent_message")
public class AgentMessageEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("thread_id")
    Long threadId;
    @TableField("run_id")
    Long runId;
    @TableField("sequence_no")
    Integer sequenceNo;
    @TableField("role")
    String role;
    @TableField("content_payload")
    String contentPayload;
    @TableField("content_digest")
    String contentDigest;
    @TableField("content_retention_expires_at")
    Instant contentRetentionExpiresAt;
    @TableField("content_redacted_at")
    Instant contentRedactedAt;
    @TableField("data_classification")
    String dataClassification;
    @TableField("safe_summary")
    String safeSummary;
    @TableField("created_by_type")
    String createdByType;
    @TableField("created_by_id")
    Long createdById;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
}
