package io.saasforge.agent.adapter.persistence.mybatis.governance;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface AgentApprovalMapper extends BaseMapper<AgentApprovalEntity> {

    @Select("""
            select a.id,
                   a.tenant_id,
                   a.source_app_id,
                   a.run_id,
                   a.run_step_id,
                   a.tool_call_id,
                   a.approval_mode,
                   a.status,
                   a.risk_level,
                   a.required_decisions,
                   a.accepted_decisions,
                   a.frozen_arguments_payload,
                   a.frozen_arguments_digest,
                   a.frozen_arguments_retention_expires_at,
                   a.frozen_arguments_redacted_at,
                   a.resource_type,
                   a.resource_id,
                   a.resource_version,
                   a.resource_digest,
                   a.precondition_digest,
                   a.policy_payload::text as policy_payload,
                   a.reason_code,
                   a.safe_reason,
                   a.expires_at,
                   a.decided_at,
                   a.consumed_at,
                   a.created_at,
                   a.updated_at,
                   a.version_no,
                   r.async_job_id
            from agent_approval a
            join agent_run r
              on r.id = a.run_id
             and r.tenant_id = a.tenant_id
             and r.source_app_id = a.source_app_id
            where a.id = #{approvalId}
              and a.tenant_id = #{tenantId}
              and a.source_app_id = #{sourceAppId}
            """)
    @Results(id = "agentApprovalMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "source_app_id", property = "sourceAppId"),
            @Result(column = "run_id", property = "runId"),
            @Result(column = "run_step_id", property = "runStepId"),
            @Result(column = "tool_call_id", property = "toolCallId"),
            @Result(column = "approval_mode", property = "approvalMode"),
            @Result(column = "status", property = "status"),
            @Result(column = "risk_level", property = "riskLevel"),
            @Result(column = "required_decisions", property = "requiredDecisions"),
            @Result(column = "accepted_decisions", property = "acceptedDecisions"),
            @Result(column = "frozen_arguments_payload", property = "frozenArgumentsPayload"),
            @Result(column = "frozen_arguments_digest", property = "frozenArgumentsDigest"),
            @Result(column = "frozen_arguments_retention_expires_at", property = "frozenArgumentsRetentionExpiresAt"),
            @Result(column = "frozen_arguments_redacted_at", property = "frozenArgumentsRedactedAt"),
            @Result(column = "resource_type", property = "resourceType"),
            @Result(column = "resource_id", property = "resourceId"),
            @Result(column = "resource_version", property = "resourceVersion"),
            @Result(column = "resource_digest", property = "resourceDigest"),
            @Result(column = "precondition_digest", property = "preconditionDigest"),
            @Result(column = "policy_payload", property = "policyPayload", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "reason_code", property = "reasonCode"),
            @Result(column = "safe_reason", property = "safeReason"),
            @Result(column = "expires_at", property = "expiresAt"),
            @Result(column = "decided_at", property = "decidedAt"),
            @Result(column = "consumed_at", property = "consumedAt"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo"),
            @Result(column = "async_job_id", property = "asyncJobId")
    })
    AgentApprovalEntity selectByIdScope(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("approvalId") Long approvalId
    );

    @Select("""
            select a.id,
                   a.tenant_id,
                   a.source_app_id,
                   a.run_id,
                   a.run_step_id,
                   a.tool_call_id,
                   a.approval_mode,
                   a.status,
                   a.risk_level,
                   a.required_decisions,
                   a.accepted_decisions,
                   a.frozen_arguments_payload,
                   a.frozen_arguments_digest,
                   a.frozen_arguments_retention_expires_at,
                   a.frozen_arguments_redacted_at,
                   a.resource_type,
                   a.resource_id,
                   a.resource_version,
                   a.resource_digest,
                   a.precondition_digest,
                   a.policy_payload::text as policy_payload,
                   a.reason_code,
                   a.safe_reason,
                   a.expires_at,
                   a.decided_at,
                   a.consumed_at,
                   a.created_at,
                   a.updated_at,
                   a.version_no,
                   r.async_job_id
            from agent_approval a
            join agent_run r
              on r.id = a.run_id
             and r.tenant_id = a.tenant_id
             and r.source_app_id = a.source_app_id
            where a.id = #{approvalId}
              and a.tenant_id = #{tenantId}
              and a.source_app_id = #{sourceAppId}
            for update of a
            """)
    @ResultMap("agentApprovalMap")
    AgentApprovalEntity selectByIdScopeForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("approvalId") Long approvalId
    );

    @Select("""
            select a.id,
                   a.tenant_id,
                   a.source_app_id,
                   a.run_id,
                   a.run_step_id,
                   a.tool_call_id,
                   a.approval_mode,
                   a.status,
                   a.risk_level,
                   a.required_decisions,
                   a.accepted_decisions,
                   a.frozen_arguments_payload,
                   a.frozen_arguments_digest,
                   a.frozen_arguments_retention_expires_at,
                   a.frozen_arguments_redacted_at,
                   a.resource_type,
                   a.resource_id,
                   a.resource_version,
                   a.resource_digest,
                   a.precondition_digest,
                   a.policy_payload::text as policy_payload,
                   a.reason_code,
                   a.safe_reason,
                   a.expires_at,
                   a.decided_at,
                   a.consumed_at,
                   a.created_at,
                   a.updated_at,
                   a.version_no,
                   r.async_job_id
            from agent_approval a
            join agent_run r
              on r.id = a.run_id
             and r.tenant_id = a.tenant_id
             and r.source_app_id = a.source_app_id
            where a.tenant_id = #{tenantId}
              and a.source_app_id = #{sourceAppId}
              and a.run_id = #{runId}
              and a.status = 'PENDING'
            order by a.id asc
            """)
    @ResultMap("agentApprovalMap")
    List<AgentApprovalEntity> selectPendingByRunId(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId
    );

    @Select("""
            select a.id,
                   a.tenant_id,
                   a.source_app_id,
                   a.run_id,
                   a.run_step_id,
                   a.tool_call_id,
                   a.approval_mode,
                   a.status,
                   a.risk_level,
                   a.required_decisions,
                   a.accepted_decisions,
                   a.frozen_arguments_payload,
                   a.frozen_arguments_digest,
                   a.frozen_arguments_retention_expires_at,
                   a.frozen_arguments_redacted_at,
                   a.resource_type,
                   a.resource_id,
                   a.resource_version,
                   a.resource_digest,
                   a.precondition_digest,
                   a.policy_payload::text as policy_payload,
                   a.reason_code,
                   a.safe_reason,
                   a.expires_at,
                   a.decided_at,
                   a.consumed_at,
                   a.created_at,
                   a.updated_at,
                   a.version_no,
                   r.async_job_id
            from agent_approval a
            join agent_run r
              on r.id = a.run_id
             and r.tenant_id = a.tenant_id
             and r.source_app_id = a.source_app_id
            where a.tenant_id = #{tenantId}
              and a.source_app_id = #{sourceAppId}
              and a.status = 'PENDING'
              and a.id > #{afterIdExclusive}
            order by a.id asc
            limit #{limit}
            """)
    @ResultMap("agentApprovalMap")
    List<AgentApprovalEntity> selectPendingPage(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("afterIdExclusive") long afterIdExclusive,
            @Param("limit") int limit
    );

    @Select("""
            select a.id,
                   a.tenant_id,
                   a.source_app_id,
                   a.run_id,
                   a.run_step_id,
                   a.tool_call_id,
                   a.approval_mode,
                   a.status,
                   a.risk_level,
                   a.required_decisions,
                   a.accepted_decisions,
                   a.frozen_arguments_payload,
                   a.frozen_arguments_digest,
                   a.frozen_arguments_retention_expires_at,
                   a.frozen_arguments_redacted_at,
                   a.resource_type,
                   a.resource_id,
                   a.resource_version,
                   a.resource_digest,
                   a.precondition_digest,
                   a.policy_payload::text as policy_payload,
                   a.reason_code,
                   a.safe_reason,
                   a.expires_at,
                   a.decided_at,
                   a.consumed_at,
                   a.created_at,
                   a.updated_at,
                   a.version_no,
                   r.async_job_id
            from agent_approval a
            join agent_run r
              on r.id = a.run_id
             and r.tenant_id = a.tenant_id
             and r.source_app_id = a.source_app_id
            where a.status = 'PENDING'
              and a.expires_at <= #{now}
              and (a.expires_at, a.id) > (#{afterExpiresAt}, #{afterIdExclusive})
              and r.status = 'WAITING_APPROVAL'
            order by a.expires_at asc, a.id asc
            limit #{limit}
            """)
    @ResultMap("agentApprovalMap")
    List<AgentApprovalEntity> selectDueCandidates(
            @Param("now") Instant now,
            @Param("afterExpiresAt") Instant afterExpiresAt,
            @Param("afterIdExclusive") long afterIdExclusive,
            @Param("limit") int limit
    );

    @Update("""
            update agent_approval
            set status = 'CANCELLED',
                decided_at = #{cancelledAt},
                updated_at = #{cancelledAt},
                version_no = version_no + 1
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and run_id = #{runId}
              and status = 'PENDING'
            """)
    int cancelAllPendingForRun(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId,
            @Param("cancelledAt") Instant cancelledAt
    );

    @Update("""
            update agent_approval
            set status = #{entity.status},
                accepted_decisions = #{entity.acceptedDecisions},
                decided_at = #{entity.decidedAt,jdbcType=TIMESTAMP},
                consumed_at = #{entity.consumedAt,jdbcType=TIMESTAMP},
                updated_at = #{entity.updatedAt},
                version_no = #{entity.versionNo}
            where id = #{entity.id}
              and tenant_id = #{entity.tenantId}
              and source_app_id = #{entity.sourceAppId}
              and version_no = #{expectedVersionNo}
            """)
    int updateIfVersionMatches(
            @Param("entity") AgentApprovalEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}
