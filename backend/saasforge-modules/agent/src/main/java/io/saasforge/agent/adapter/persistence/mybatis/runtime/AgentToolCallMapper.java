package io.saasforge.agent.adapter.persistence.mybatis.runtime;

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
public interface AgentToolCallMapper extends BaseMapper<AgentToolCallEntity> {

    @Select(
            """
            select exists(select 1 from agent_tool_call
                where tenant_id=#{tenantId} and source_app_id=#{sourceAppId} and run_id=#{runId}
                  and status in ('EXECUTING', 'UNKNOWN'))
            """)
    boolean hasUncertainCall(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId);

    @Select(
            """
            select t.id,
                   t.tenant_id,
                   t.source_app_id,
                   t.run_id,
                   t.sdk_tool_call_id,
                   t.run_step_id,
                   t.capability_version_id,
                   t.capability_code,
                   t.capability_version,
                   t.arguments_payload,
                   t.arguments_digest,
                   t.arguments_retention_expires_at,
                   t.arguments_redacted_at,
                   t.result_payload,
                   t.result_digest,
                   t.result_retention_expires_at,
                   t.result_redacted_at,
                   t.attempt_output_digest,
                   t.attempt_output_error_code,
                   t.safe_result_summary::text as safe_result_summary,
                   t.resource_type,
                   t.resource_id,
                   t.resource_version,
                   t.resource_digest,
                   t.precondition_digest,
                   t.risk_level,
                   t.minimum_approval_mode,
                   t.approval_id,
                   t.idempotency_key,
                   t.external_receipt_ref,
                   t.status,
                   t.started_at,
                   t.finished_at,
                   t.created_at,
                   t.updated_at,
                   t.version_no
            from agent_tool_call t
            where t.run_id = #{runId} and t.sdk_tool_call_id = #{sdkToolCallId}
              and t.tenant_id = #{tenantId}
              and t.source_app_id = #{sourceAppId}
            """)
    @ResultMap("agentToolCallMap")
    AgentToolCallEntity selectBySdkToolCallId(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId,
            @Param("sdkToolCallId") String sdkToolCallId);

    @Select(
            """
            select t.id,
                   t.tenant_id,
                   t.source_app_id,
                   t.run_id,
                   t.sdk_tool_call_id,
                   t.run_step_id,
                   t.capability_version_id,
                   t.capability_code,
                   t.capability_version,
                   t.arguments_payload,
                   t.arguments_digest,
                   t.arguments_retention_expires_at,
                   t.arguments_redacted_at,
                   t.result_payload,
                   t.result_digest,
                   t.result_retention_expires_at,
                   t.result_redacted_at,
                   t.attempt_output_digest,
                   t.attempt_output_error_code,
                   t.safe_result_summary::text as safe_result_summary,
                   t.resource_type,
                   t.resource_id,
                   t.resource_version,
                   t.resource_digest,
                   t.precondition_digest,
                   t.risk_level,
                   t.minimum_approval_mode,
                   t.approval_id,
                   t.idempotency_key,
                   t.external_receipt_ref,
                   t.status,
                   t.started_at,
                   t.finished_at,
                   t.created_at,
                   t.updated_at,
                   t.version_no
            from agent_tool_call t
            where t.id = #{toolCallId}
              and t.tenant_id = #{tenantId}
              and t.source_app_id = #{sourceAppId}
            """)
    @Results(
            id = "agentToolCallMap",
            value = {
                @Result(column = "id", property = "id"),
                @Result(column = "tenant_id", property = "tenantId"),
                @Result(column = "source_app_id", property = "sourceAppId"),
                @Result(column = "run_id", property = "runId"),
                @Result(column = "sdk_tool_call_id", property = "sdkToolCallId"),
                @Result(column = "run_step_id", property = "runStepId"),
                @Result(column = "capability_version_id", property = "capabilityVersionId"),
                @Result(column = "capability_code", property = "capabilityCode"),
                @Result(column = "capability_version", property = "capabilityVersion"),
                @Result(column = "arguments_payload", property = "argumentsPayload"),
                @Result(column = "arguments_digest", property = "argumentsDigest"),
                @Result(
                        column = "arguments_retention_expires_at",
                        property = "argumentsRetentionExpiresAt"),
                @Result(column = "arguments_redacted_at", property = "argumentsRedactedAt"),
                @Result(column = "result_payload", property = "resultPayload"),
                @Result(column = "result_digest", property = "resultDigest"),
                @Result(
                        column = "result_retention_expires_at",
                        property = "resultRetentionExpiresAt"),
                @Result(column = "result_redacted_at", property = "resultRedactedAt"),
                @Result(column = "attempt_output_digest", property = "attemptOutputDigest"),
                @Result(column = "attempt_output_error_code", property = "attemptOutputErrorCode"),
                @Result(
                        column = "safe_result_summary",
                        property = "safeResultSummary",
                        typeHandler = JsonbStringTypeHandler.class),
                @Result(column = "resource_type", property = "resourceType"),
                @Result(column = "resource_id", property = "resourceId"),
                @Result(column = "resource_version", property = "resourceVersion"),
                @Result(column = "resource_digest", property = "resourceDigest"),
                @Result(column = "precondition_digest", property = "preconditionDigest"),
                @Result(column = "risk_level", property = "riskLevel"),
                @Result(column = "minimum_approval_mode", property = "minimumApprovalMode"),
                @Result(column = "approval_id", property = "approvalId"),
                @Result(column = "idempotency_key", property = "idempotencyKey"),
                @Result(column = "external_receipt_ref", property = "externalReceiptRef"),
                @Result(column = "status", property = "status"),
                @Result(column = "started_at", property = "startedAt"),
                @Result(column = "finished_at", property = "finishedAt"),
                @Result(column = "created_at", property = "createdAt"),
                @Result(column = "updated_at", property = "updatedAt"),
                @Result(column = "version_no", property = "versionNo")
            })
    AgentToolCallEntity selectByIdScope(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("toolCallId") Long toolCallId);

    @Select(
            """
            select t.id,
                   t.tenant_id,
                   t.source_app_id,
                   t.run_id,
                   t.sdk_tool_call_id,
                   t.run_step_id,
                   t.capability_version_id,
                   t.capability_code,
                   t.capability_version,
                   t.arguments_payload,
                   t.arguments_digest,
                   t.arguments_retention_expires_at,
                   t.arguments_redacted_at,
                   t.result_payload,
                   t.result_digest,
                   t.result_retention_expires_at,
                   t.result_redacted_at,
                   t.attempt_output_digest,
                   t.attempt_output_error_code,
                   t.safe_result_summary::text as safe_result_summary,
                   t.resource_type,
                   t.resource_id,
                   t.resource_version,
                   t.resource_digest,
                   t.precondition_digest,
                   t.risk_level,
                   t.minimum_approval_mode,
                   t.approval_id,
                   t.idempotency_key,
                   t.external_receipt_ref,
                   t.status,
                   t.started_at,
                   t.finished_at,
                   t.created_at,
                   t.updated_at,
                   t.version_no
            from agent_tool_call t
            where t.id = #{toolCallId}
              and t.tenant_id = #{tenantId}
              and t.source_app_id = #{sourceAppId}
            for update
            """)
    @ResultMap("agentToolCallMap")
    AgentToolCallEntity selectByIdScopeForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("toolCallId") Long toolCallId);

    @Select(
            """
            select t.id,
                   t.tenant_id,
                   t.source_app_id,
                   t.run_id,
                   t.sdk_tool_call_id,
                   t.run_step_id,
                   t.capability_version_id,
                   t.capability_code,
                   t.capability_version,
                   t.arguments_payload,
                   t.arguments_digest,
                   t.arguments_retention_expires_at,
                   t.arguments_redacted_at,
                   t.result_payload,
                   t.result_digest,
                   t.result_retention_expires_at,
                   t.result_redacted_at,
                   t.attempt_output_digest,
                   t.attempt_output_error_code,
                   t.safe_result_summary::text as safe_result_summary,
                   t.resource_type,
                   t.resource_id,
                   t.resource_version,
                   t.resource_digest,
                   t.precondition_digest,
                   t.risk_level,
                   t.minimum_approval_mode,
                   t.approval_id,
                   t.idempotency_key,
                   t.external_receipt_ref,
                   t.status,
                   t.started_at,
                   t.finished_at,
                   t.created_at,
                   t.updated_at,
                   t.version_no
            from agent_tool_call t
            where t.tenant_id = #{tenantId}
              and t.source_app_id = #{sourceAppId}
              and t.run_id = #{runId}
              and t.status in ('PROPOSED', 'WAITING_APPROVAL', 'APPROVED', 'EXECUTING')
            order by t.id asc
            """)
    @ResultMap("agentToolCallMap")
    List<AgentToolCallEntity> selectPendingByRunId(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId);

    @Select(
            """
            select t.id,
                   t.tenant_id,
                   t.source_app_id,
                   t.run_id,
                   t.sdk_tool_call_id,
                   t.run_step_id,
                   t.capability_version_id,
                   t.capability_code,
                   t.capability_version,
                   t.arguments_payload,
                   t.arguments_digest,
                   t.arguments_retention_expires_at,
                   t.arguments_redacted_at,
                   t.result_payload,
                   t.result_digest,
                   t.result_retention_expires_at,
                   t.result_redacted_at,
                   t.attempt_output_digest,
                   t.attempt_output_error_code,
                   t.safe_result_summary::text as safe_result_summary,
                   t.resource_type,
                   t.resource_id,
                   t.resource_version,
                   t.resource_digest,
                   t.precondition_digest,
                   t.risk_level,
                   t.minimum_approval_mode,
                   t.approval_id,
                   t.idempotency_key,
                   t.external_receipt_ref,
                   t.status,
                   t.started_at,
                   t.finished_at,
                   t.created_at,
                   t.updated_at,
                   t.version_no
            from agent_tool_call t
            where t.tenant_id = #{tenantId}
              and t.source_app_id = #{sourceAppId}
              and t.run_id = #{runId}
              and t.id > #{afterIdExclusive}
            order by t.id asc
            limit #{limit}
            """)
    @ResultMap("agentToolCallMap")
    List<AgentToolCallEntity> selectByRunId(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId,
            @Param("afterIdExclusive") long afterIdExclusive,
            @Param("limit") int limit);

    @Select(
            """
select t.id,
       t.tenant_id,
       t.source_app_id,
       t.run_id,
       t.sdk_tool_call_id,
       t.run_step_id,
       t.capability_version_id,
       t.capability_code,
       t.capability_version,
       t.arguments_payload,
       t.arguments_digest,
       t.arguments_retention_expires_at,
       t.arguments_redacted_at,
       t.result_payload,
       t.result_digest,
       t.result_retention_expires_at,
       t.result_redacted_at,
       t.attempt_output_digest,
       t.attempt_output_error_code,
       t.safe_result_summary::text as safe_result_summary,
       t.resource_type,
       t.resource_id,
       t.resource_version,
       t.resource_digest,
       t.precondition_digest,
       t.risk_level,
       t.minimum_approval_mode,
       t.approval_id,
       t.idempotency_key,
       t.external_receipt_ref,
       t.status,
       t.started_at,
       t.finished_at,
       t.created_at,
       t.updated_at,
       t.version_no
from agent_tool_call t
where t.tenant_id = #{tenantId}
  and t.source_app_id = #{sourceAppId}
  and t.run_id = #{runId}
  and t.idempotency_key = #{idempotencyKey}
  and t.status in ('SUCCEEDED', 'FAILED', 'UNKNOWN', 'REJECTED', 'EXPIRED', 'CANCELLED')
order by t.id asc
limit 1
""")
    @ResultMap("agentToolCallMap")
    AgentToolCallEntity selectTerminalByIdempotencyKey(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId,
            @Param("idempotencyKey") String idempotencyKey);

    @Select(
            """
            select t.id
            from agent_tool_call t
            where t.tenant_id = #{tenantId}
              and t.source_app_id = #{sourceAppId}
              and t.run_id = #{runId}
              and t.status = 'EXECUTING'
            order by t.id asc
            """)
    List<Long> selectExecutingIdsForRun(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId);

    @Update(
            """
update agent_tool_call
set capability_version_id = #{entity.capabilityVersionId},
    capability_code = #{entity.capabilityCode},
    capability_version = #{entity.capabilityVersion},
    arguments_payload = #{entity.argumentsPayload},
    arguments_digest = #{entity.argumentsDigest},
    arguments_retention_expires_at = #{entity.argumentsRetentionExpiresAt},
    arguments_redacted_at = #{entity.argumentsRedactedAt,jdbcType=TIMESTAMP},
    result_payload = #{entity.resultPayload},
    result_digest = #{entity.resultDigest,jdbcType=VARCHAR},
    result_retention_expires_at = #{entity.resultRetentionExpiresAt,jdbcType=TIMESTAMP},
    result_redacted_at = #{entity.resultRedactedAt,jdbcType=TIMESTAMP},
    attempt_output_digest = #{entity.attemptOutputDigest,jdbcType=VARCHAR},
    attempt_output_error_code = #{entity.attemptOutputErrorCode,jdbcType=VARCHAR},
    safe_result_summary = #{entity.safeResultSummary,jdbcType=OTHER,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
    resource_type = #{entity.resourceType,jdbcType=VARCHAR},
    resource_id = #{entity.resourceId,jdbcType=VARCHAR},
    resource_version = #{entity.resourceVersion,jdbcType=VARCHAR},
    resource_digest = #{entity.resourceDigest,jdbcType=VARCHAR},
    precondition_digest = #{entity.preconditionDigest,jdbcType=VARCHAR},
    risk_level = #{entity.riskLevel},
    minimum_approval_mode = #{entity.minimumApprovalMode},
    approval_id = #{entity.approvalId,jdbcType=BIGINT},
    external_receipt_ref = #{entity.externalReceiptRef,jdbcType=VARCHAR},
    status = #{entity.status},
    started_at = #{entity.startedAt,jdbcType=TIMESTAMP},
    finished_at = #{entity.finishedAt,jdbcType=TIMESTAMP},
    updated_at = #{entity.updatedAt},
    version_no = #{entity.versionNo}
where id = #{entity.id}
  and tenant_id = #{entity.tenantId}
  and source_app_id = #{entity.sourceAppId}
  and version_no = #{expectedVersionNo}
""")
    int updateIfVersionMatches(
            @Param("entity") AgentToolCallEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo);

    @Update(
            """
            update agent_tool_call
            set status = 'CANCELLED',
                attempt_output_error_code = #{safeReasonCode},
                finished_at = #{terminalAt},
                updated_at = #{terminalAt},
                version_no = version_no + 1
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and run_id = #{runId}
              and status in ('PROPOSED', 'WAITING_APPROVAL', 'APPROVED')
            """)
    int cancelAllActiveBeforeExecution(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId,
            @Param("terminalAt") Instant terminalAt,
            @Param("safeReasonCode") String safeReasonCode);

    @Update(
            """
            update agent_tool_call
            set status = 'UNKNOWN',
                result_payload = null,
                result_digest = null,
                result_retention_expires_at = null,
                result_redacted_at = null,
                attempt_output_error_code = #{safeReasonCode},
                finished_at = #{terminalAt},
                updated_at = #{terminalAt},
                version_no = version_no + 1
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and run_id = #{runId}
              and status = 'EXECUTING'
            """)
    int markExecutingUnknownForRun(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId,
            @Param("terminalAt") Instant terminalAt,
            @Param("safeReasonCode") String safeReasonCode);
}
