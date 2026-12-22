package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("agent_thread")
public class AgentThreadEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;
    @TableField("tenant_id")
    Long tenantId;
    @TableField("source_app_id")
    Long sourceAppId;
    @TableField("agent_definition_id")
    Long agentDefinitionId;
    @TableField("agent_release_id")
    Long agentReleaseId;
    @TableField("execution_purpose")
    String executionPurpose;
    @TableField("created_by_type")
    String createdByType;
    @TableField("created_by_id")
    Long createdById;
    @TableField("authentication_method")
    String authenticationMethod;
    @TableField("idempotency_key")
    String idempotencyKey;
    @TableField("request_hash")
    String requestHash;
    @TableField("last_message_sequence")
    Integer lastMessageSequence;
    @TableField("created_at")
    Instant createdAt;
    @TableField("updated_at")
    Instant updatedAt;
    @TableField("version_no")
    Long versionNo;
}
