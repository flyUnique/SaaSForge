package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.Instant;

@TableName("agent_run")
public class AgentRunEntity {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    Long id;

    @TableField("tenant_id")
    Long tenantId;

    @TableField("source_app_id")
    Long sourceAppId;

    @TableField("thread_id")
    Long threadId;

    @TableField("agent_release_id")
    Long agentReleaseId;

    @TableField("execution_purpose")
    String executionPurpose;

    @TableField("input_message_id")
    Long inputMessageId;

    @TableField("final_message_id")
    Long finalMessageId;

    @TableField("async_job_id")
    Long asyncJobId;

    @TableField("idempotency_key")
    String idempotencyKey;

    @TableField("request_hash")
    String requestHash;

    @TableField("status")
    String status;

    @TableField("app_code")
    String appCode;

    @TableField("app_name")
    String appName;

    @TableField("app_version")
    Long appVersion;

    @TableField("principal_type")
    String principalType;

    @TableField("principal_id")
    Long principalId;

    @TableField("authentication_method")
    String authenticationMethod;

    @TableField("session_id")
    String sessionId;

    @TableField("trace_id")
    String traceId;

    @TableField("role_digest")
    String roleDigest;

    @TableField("permission_digest")
    String permissionDigest;

    @TableField("data_scope_digest")
    String dataScopeDigest;

    @TableField("org_context_digest")
    String orgContextDigest;

    @TableField("deadline_at")
    Instant deadlineAt;

    @TableField("last_event_sequence")
    Long lastEventSequence;

    @TableField("queued_at")
    Instant queuedAt;

    @TableField("started_at")
    Instant startedAt;

    @TableField("waiting_at")
    Instant waitingAt;

    @TableField("cancel_requested_at")
    Instant cancelRequestedAt;

    @TableField("terminal_at")
    Instant terminalAt;

    @TableField("terminal_actor_id")
    Long terminalActorId;

    @TableField("terminal_reason_code")
    String terminalReasonCode;

    @TableField("created_at")
    Instant createdAt;

    @TableField("updated_at")
    Instant updatedAt;

    @TableField("version_no")
    Long versionNo;
}
