package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.port.runtime.AgentRunRepository;

import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Insert;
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
public interface AgentRunMapper extends BaseMapper<AgentRunEntity> {

    @Insert("""
            insert into agent_run (
                id, tenant_id, source_app_id, thread_id, agent_release_id, execution_purpose,
                input_message_id, final_message_id, async_job_id, idempotency_key, request_hash, status,
                app_code, app_name, app_version, principal_type, principal_id, authentication_method,
                session_id, trace_id, role_digest, permission_digest, data_scope_digest, org_context_digest,
                deadline_at, last_event_sequence, queued_at, started_at, waiting_at, cancel_requested_at,
                terminal_at, terminal_actor_id, terminal_reason_code, created_at, updated_at, version_no
            ) values (
                #{id}, #{tenantId}, #{sourceAppId}, #{threadId}, #{agentReleaseId}, #{executionPurpose},
                #{inputMessageId}, #{finalMessageId}, #{asyncJobId}, #{idempotencyKey}, #{requestHash}, #{status},
                #{appCode}, #{appName}, #{appVersion}, #{principalType}, #{principalId}, #{authenticationMethod},
                #{sessionId}, #{traceId}, #{roleDigest}, #{permissionDigest}, #{dataScopeDigest}, #{orgContextDigest},
                #{deadlineAt}, #{lastEventSequence}, #{queuedAt}, #{startedAt}, #{waitingAt}, #{cancelRequestedAt},
                #{terminalAt}, #{terminalActorId}, #{terminalReasonCode}, #{createdAt}, #{updatedAt}, #{versionNo}
            )
            on conflict do nothing
            """)
    int insertIfAbsent(AgentRunEntity run);

    @Select(
            """
            <script>
            select exists(
                select 1
                from agent_run r
                where r.source_app_id = #{sourceAppId}
                  and r.agent_release_id = #{releaseId}
                <if test="tenantId != null">
                  and r.tenant_id = #{tenantId}
                </if>
            )
            </script>
            """)
    boolean existsByRelease(
            @Param("sourceAppId") Long sourceAppId,
            @Param("tenantId") Long tenantId,
            @Param("releaseId") Long releaseId);

    @Select(
            """
            select r.tenant_id,
                   r.source_app_id
            from agent_run r
            where r.tenant_id = #{tenantId}
              and r.id = #{runId}
            """)
    @Results(
            id = "agentRunScopeMap",
            value = {
                @Result(column = "tenant_id", property = "tenantId"),
                @Result(column = "source_app_id", property = "sourceAppId")
            })
    AgentRunEntity selectScopeByTenantAndId(
            @Param("tenantId") Long tenantId, @Param("runId") Long runId);

    @Select(
            """
            select r.id,
                   r.tenant_id,
                   r.source_app_id,
                   r.thread_id,
                   r.agent_release_id,
                   r.execution_purpose,
                   r.input_message_id,
                   r.final_message_id,
                   r.async_job_id,
                   r.idempotency_key,
                   r.request_hash,
                   r.status,
                   r.app_code,
                   r.app_name,
                   r.app_version,
                   r.principal_type,
                   r.principal_id,
                   r.authentication_method,
                   r.session_id,
                   r.trace_id,
                   r.role_digest,
                   r.permission_digest,
                   r.data_scope_digest,
                   r.org_context_digest,
                   r.deadline_at,
                   r.last_event_sequence,
                   r.queued_at,
                   r.started_at,
                   r.waiting_at,
                   r.cancel_requested_at,
                   r.terminal_at,
                   r.terminal_actor_id,
                   r.terminal_reason_code,
                   r.created_at,
                   r.updated_at,
                   r.version_no
            from agent_run r
            where r.id = #{runId}
              and r.tenant_id = #{tenantId}
              and r.source_app_id = #{sourceAppId}
            """)
    @Results(
            id = "agentRunMap",
            value = {
                @Result(column = "id", property = "id"),
                @Result(column = "tenant_id", property = "tenantId"),
                @Result(column = "source_app_id", property = "sourceAppId"),
                @Result(column = "thread_id", property = "threadId"),
                @Result(column = "agent_release_id", property = "agentReleaseId"),
                @Result(column = "execution_purpose", property = "executionPurpose"),
                @Result(column = "input_message_id", property = "inputMessageId"),
                @Result(column = "final_message_id", property = "finalMessageId"),
                @Result(column = "async_job_id", property = "asyncJobId"),
                @Result(column = "idempotency_key", property = "idempotencyKey"),
                @Result(column = "request_hash", property = "requestHash"),
                @Result(column = "status", property = "status"),
                @Result(column = "app_code", property = "appCode"),
                @Result(column = "app_name", property = "appName"),
                @Result(column = "app_version", property = "appVersion"),
                @Result(column = "principal_type", property = "principalType"),
                @Result(column = "principal_id", property = "principalId"),
                @Result(column = "authentication_method", property = "authenticationMethod"),
                @Result(column = "session_id", property = "sessionId"),
                @Result(column = "trace_id", property = "traceId"),
                @Result(column = "role_digest", property = "roleDigest"),
                @Result(column = "permission_digest", property = "permissionDigest"),
                @Result(column = "data_scope_digest", property = "dataScopeDigest"),
                @Result(column = "org_context_digest", property = "orgContextDigest"),
                @Result(column = "deadline_at", property = "deadlineAt"),
                @Result(column = "last_event_sequence", property = "lastEventSequence"),
                @Result(column = "queued_at", property = "queuedAt"),
                @Result(column = "started_at", property = "startedAt"),
                @Result(column = "waiting_at", property = "waitingAt"),
                @Result(column = "cancel_requested_at", property = "cancelRequestedAt"),
                @Result(column = "terminal_at", property = "terminalAt"),
                @Result(column = "terminal_actor_id", property = "terminalActorId"),
                @Result(column = "terminal_reason_code", property = "terminalReasonCode"),
                @Result(column = "created_at", property = "createdAt"),
                @Result(column = "updated_at", property = "updatedAt"),
                @Result(column = "version_no", property = "versionNo")
            })
    AgentRunEntity selectByIdScope(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId);

    @Select(
            """
            select r.id,
                   r.tenant_id,
                   r.source_app_id,
                   r.thread_id,
                   r.agent_release_id,
                   r.execution_purpose,
                   r.input_message_id,
                   r.final_message_id,
                   r.async_job_id,
                   r.idempotency_key,
                   r.request_hash,
                   r.status,
                   r.app_code,
                   r.app_name,
                   r.app_version,
                   r.principal_type,
                   r.principal_id,
                   r.authentication_method,
                   r.session_id,
                   r.trace_id,
                   r.role_digest,
                   r.permission_digest,
                   r.data_scope_digest,
                   r.org_context_digest,
                   r.deadline_at,
                   r.last_event_sequence,
                   r.queued_at,
                   r.started_at,
                   r.waiting_at,
                   r.cancel_requested_at,
                   r.terminal_at,
                   r.terminal_actor_id,
                   r.terminal_reason_code,
                   r.created_at,
                   r.updated_at,
                   r.version_no
            from agent_run r
            where r.id = #{runId}
              and r.tenant_id = #{tenantId}
              and r.source_app_id = #{sourceAppId}
            for update
            """)
    @ResultMap("agentRunMap")
    AgentRunEntity selectByIdScopeForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId);

    @Select(
            """
            select r.id,
                   r.tenant_id,
                   r.source_app_id,
                   r.thread_id,
                   r.agent_release_id,
                   r.execution_purpose,
                   r.input_message_id,
                   r.final_message_id,
                   r.async_job_id,
                   r.idempotency_key,
                   r.request_hash,
                   r.status,
                   r.app_code,
                   r.app_name,
                   r.app_version,
                   r.principal_type,
                   r.principal_id,
                   r.authentication_method,
                   r.session_id,
                   r.trace_id,
                   r.role_digest,
                   r.permission_digest,
                   r.data_scope_digest,
                   r.org_context_digest,
                   r.deadline_at,
                   r.last_event_sequence,
                   r.queued_at,
                   r.started_at,
                   r.waiting_at,
                   r.cancel_requested_at,
                   r.terminal_at,
                   r.terminal_actor_id,
                   r.terminal_reason_code,
                   r.created_at,
                   r.updated_at,
                   r.version_no
            from agent_run r
            where r.tenant_id = #{tenantId}
              and r.source_app_id = #{sourceAppId}
              and r.thread_id = #{threadId}
              and r.idempotency_key = #{idempotencyKey}
            order by r.id asc
            limit 1
            """)
    @ResultMap("agentRunMap")
    AgentRunEntity selectByThreadAndIdempotencyKey(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("threadId") Long threadId,
            @Param("idempotencyKey") String idempotencyKey);

    @Select(
            """
            select r.id,
                   r.tenant_id,
                   r.source_app_id,
                   r.thread_id,
                   r.agent_release_id,
                   r.execution_purpose,
                   r.input_message_id,
                   r.final_message_id,
                   r.async_job_id,
                   r.idempotency_key,
                   r.request_hash,
                   r.status,
                   r.app_code,
                   r.app_name,
                   r.app_version,
                   r.principal_type,
                   r.principal_id,
                   r.authentication_method,
                   r.session_id,
                   r.trace_id,
                   r.role_digest,
                   r.permission_digest,
                   r.data_scope_digest,
                   r.org_context_digest,
                   r.deadline_at,
                   r.last_event_sequence,
                   r.queued_at,
                   r.started_at,
                   r.waiting_at,
                   r.cancel_requested_at,
                   r.terminal_at,
                   r.terminal_actor_id,
                   r.terminal_reason_code,
                   r.created_at,
                   r.updated_at,
                   r.version_no
            from agent_run r
            where r.tenant_id = #{tenantId}
              and r.source_app_id = #{sourceAppId}
              and r.thread_id = #{threadId}
              and r.status in ('QUEUED', 'RUNNING', 'WAITING_APPROVAL', 'CANCEL_REQUESTED')
            order by r.created_at desc, r.id desc
            limit 1
            """)
    @ResultMap("agentRunMap")
    AgentRunEntity selectActiveByThreadId(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("threadId") Long threadId);

    @Select(
            """
            <script>
            select r.id, r.thread_id, r.agent_release_id, r.input_message_id, r.async_job_id,
                   r.status, r.last_event_sequence, r.terminal_reason_code,
                   r.created_at, r.deadline_at, r.started_at, r.terminal_at, r.trace_id, r.version_no
            from agent_run r
            join agent_thread t
              on t.tenant_id = r.tenant_id and t.source_app_id = r.source_app_id and t.id = r.thread_id
            where r.tenant_id = #{tenantId}
              and r.source_app_id = #{sourceAppId}
              and t.created_by_type = #{creatorType}
              and t.created_by_id = #{creatorId}
              and r.status in
              <foreach collection="statuses" item="status" open="(" separator="," close=")">
                #{status}
              </foreach>
              and r.created_at &gt;= #{createdFromInclusive}
              and r.created_at &lt; #{createdToExclusive}
            <if test="beforeRunIdExclusive != null">
              and r.id &lt; #{beforeRunIdExclusive}
            </if>
            order by r.id desc
            limit #{limit}
            </script>
            """)
    @ConstructorArgs({
        @Arg(column = "id", javaType = Long.class, id = true),
        @Arg(column = "thread_id", javaType = Long.class),
        @Arg(column = "agent_release_id", javaType = Long.class),
        @Arg(column = "input_message_id", javaType = Long.class),
        @Arg(column = "async_job_id", javaType = Long.class),
        @Arg(column = "status", javaType = AgentRunStatus.class),
        @Arg(column = "last_event_sequence", javaType = long.class),
        @Arg(column = "terminal_reason_code", javaType = String.class),
        @Arg(column = "created_at", javaType = Instant.class),
        @Arg(column = "deadline_at", javaType = Instant.class),
        @Arg(column = "started_at", javaType = Instant.class),
        @Arg(column = "terminal_at", javaType = Instant.class),
        @Arg(column = "trace_id", javaType = String.class),
        @Arg(column = "version_no", javaType = long.class)
    })
    List<AgentRunRepository.Summary> selectPage(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("creatorType") String creatorType,
            @Param("creatorId") Long creatorId,
            @Param("statuses") List<String> statuses,
            @Param("createdFromInclusive") Instant createdFromInclusive,
            @Param("createdToExclusive") Instant createdToExclusive,
            @Param("beforeRunIdExclusive") Long beforeRunIdExclusive,
            @Param("limit") int limit);

    @Select(
            """
select exists(select 1 from agent_run r where r.tenant_id=#{scope.tenantId} and r.source_app_id=#{scope.sourceAppId} and r.id=#{runId} and r.status = 'WAITING_APPROVAL' and (
    exists(select 1 from agent_approval a where a.tenant_id=r.tenant_id and a.source_app_id=r.source_app_id and a.run_id=r.id and a.status in ('REJECTED','EXPIRED','CANCELLED'))
    or (exists(select 1 from agent_approval a where a.tenant_id=r.tenant_id and a.source_app_id=r.source_app_id and a.run_id=r.id and a.status='APPROVED')
        and not exists(select 1 from agent_approval a where a.tenant_id=r.tenant_id and a.source_app_id=r.source_app_id and a.run_id=r.id and a.status='PENDING')))
)
""")
    boolean approvalResumeReady(
            @Param("scope") io.saasforge.agent.core.scope.AgentRuntimeScope scope,
            @Param("runId") Long runId);

    @Select(
            """
select r.tenant_id,r.source_app_id,r.id as run_id,r.async_job_id,r.version_no as run_version
from agent_run r where r.id>#{afterRunIdExclusive} and r.status = 'WAITING_APPROVAL' and (
    exists(select 1 from agent_approval a where a.tenant_id=r.tenant_id and a.source_app_id=r.source_app_id and a.run_id=r.id and a.status in ('REJECTED','EXPIRED','CANCELLED'))
    or (exists(select 1 from agent_approval a where a.tenant_id=r.tenant_id and a.source_app_id=r.source_app_id and a.run_id=r.id and a.status='APPROVED')
        and not exists(select 1 from agent_approval a where a.tenant_id=r.tenant_id and a.source_app_id=r.source_app_id and a.run_id=r.id and a.status='PENDING')))
 order by r.id limit #{limit}
""")
    @Results(
            id = "agentRunWakeCandidateRowMap",
            value = {
                @Result(column = "tenant_id", property = "tenantId"),
                @Result(column = "source_app_id", property = "sourceAppId"),
                @Result(column = "run_id", property = "runId"),
                @Result(column = "async_job_id", property = "asyncJobId"),
                @Result(column = "run_version", property = "runVersion")
            })
    List<AgentRunWakeCandidateRow> selectApprovalResumeCandidates(
            @Param("afterRunIdExclusive") long afterRunIdExclusive, @Param("limit") int limit);

    @Select(
            """
select r.tenant_id,
       r.source_app_id,
       r.id as run_id,
       r.async_job_id,
       r.version_no as run_version,
       r.deadline_at
from agent_run r
where r.id > #{afterRunIdExclusive}
  and (r.status in ('QUEUED', 'RUNNING', 'WAITING_APPROVAL', 'CANCEL_REQUESTED')
      or (r.status in ('FAILED','CANCELLED','EXPIRED') and exists(
          select 1 from async_job j where j.tenant_id=r.tenant_id and j.source_app_id=r.source_app_id
          and j.job_id=r.async_job_id and j.job_type='agent_run' and j.biz_type='AGENT_RUN'
          and j.biz_id=cast(r.id as text) and j.status in ('PENDING','RUNNING','WAITING_RETRY','WAITING_INPUT','WAITING_CALLBACK'))))
order by r.id asc
limit #{limit}
""")
    @Results(
            id = "agentRunDeliveryCandidateRowMap",
            value = {
                @Result(column = "tenant_id", property = "tenantId"),
                @Result(column = "source_app_id", property = "sourceAppId"),
                @Result(column = "run_id", property = "runId"),
                @Result(column = "async_job_id", property = "asyncJobId"),
                @Result(column = "run_version", property = "runVersion"),
                @Result(column = "deadline_at", property = "deadlineAt")
            })
    List<AgentRunDeliveryCandidateRow> selectDeliveryReconciliationCandidates(
            @Param("afterRunIdExclusive") long afterRunIdExclusive, @Param("limit") int limit);

    @Update(
            """
            update agent_run
            set final_message_id = #{entity.finalMessageId,jdbcType=BIGINT},
                status = #{entity.status},
                deadline_at = #{entity.deadlineAt},
                last_event_sequence = #{entity.lastEventSequence},
                started_at = #{entity.startedAt,jdbcType=TIMESTAMP},
                waiting_at = #{entity.waitingAt,jdbcType=TIMESTAMP},
                cancel_requested_at = #{entity.cancelRequestedAt,jdbcType=TIMESTAMP},
                terminal_at = #{entity.terminalAt,jdbcType=TIMESTAMP},
                terminal_actor_id = #{entity.terminalActorId,jdbcType=BIGINT},
                terminal_reason_code = #{entity.terminalReasonCode,jdbcType=VARCHAR},
                updated_at = #{entity.updatedAt},
                version_no = #{entity.versionNo}
            where id = #{entity.id}
              and tenant_id = #{entity.tenantId}
              and source_app_id = #{entity.sourceAppId}
              and version_no = #{expectedVersionNo}
            """)
    int updateIfVersionMatches(
            @Param("entity") AgentRunEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo);
}
