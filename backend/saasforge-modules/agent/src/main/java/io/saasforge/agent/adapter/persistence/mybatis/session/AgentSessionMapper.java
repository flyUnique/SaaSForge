package io.saasforge.agent.adapter.persistence.mybatis.session;

import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.session.AgentSessionLease;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository.ContinuationStatus;

import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AgentSessionMapper {
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
            select s.execution_blocked_at is not null as execution_blocked,
                   s.invalidated_at is not null as invalidated,
                   case when s.execution_blocked_at is not null or s.invalidated_at is not null
                        then false else (
            """ + AgentSessionSourceMapper.DIRECTORY_UNAVAILABLE + """
                   ) end as directory_unavailable
            from agent_scope_session s
            where s.tenant_id = #{key.scope.tenantId} and s.source_app_id = #{key.scope.sourceAppId}
              and s.requested_by_type = #{key.principalType} and s.requested_by_id = #{key.principalId}
              and s.thread_id = #{key.threadId} and s.agent_release_id = #{key.agentReleaseId}
            """)
    @ConstructorArgs({
            @Arg(column = "execution_blocked", javaType = boolean.class),
            @Arg(column = "invalidated", javaType = boolean.class),
            @Arg(column = "directory_unavailable", javaType = boolean.class)
    })
    ContinuationStatus selectContinuationStatus(@Param("key") AgentSessionKey key, @Param("lockRows") boolean lockRows);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(AgentSessionSourceMapper.DIRECTORY_UNAVAILABLE)
    boolean directoryUnavailable(@Param("key") AgentSessionKey key, @Param("lockRows") boolean lockRows);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
            select not exists (
                select 1 from agent_scope_session s
                join agent_run a on a.source_app_id=s.source_app_id and a.tenant_id=s.tenant_id
                    and a.id=s.active_run_id and a.agent_release_id=s.agent_release_id and a.thread_id=s.thread_id
                where s.id=#{lease.sessionId} and s.tenant_id=#{lease.key.scope.tenantId}
                  and s.source_app_id=#{lease.key.scope.sourceAppId} and s.active_run_id=#{lease.runId}
                  and s.thread_id=#{lease.key.threadId} and s.agent_release_id=#{lease.key.agentReleaseId}
                  and s.requested_by_type=#{lease.key.principalType} and s.requested_by_id=#{lease.key.principalId}
                  and s.fence=#{lease.fence} and s.async_job_id=#{lease.asyncJobId}
                  and agent_directory_admit(s.source_app_id,s.tenant_id,'DEFINITION',s.agent_release_id,
                                            true,least(s.created_at,a.created_at),null))
            """)
    boolean directoryBlocked(@Param("lease") AgentSessionLease lease);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
select exists(select 1 from agent_scope_session where tenant_id=#{key.scope.tenantId} and source_app_id=#{key.scope.sourceAppId}
and requested_by_type=#{key.principalType} and requested_by_id=#{key.principalId}
and thread_id=#{key.threadId} and agent_release_id=#{key.agentReleaseId} and execution_blocked_at is not null)
""")
    boolean executionBlocked(@Param("key") AgentSessionKey key);

    @Update(
            """
update agent_scope_session set execution_blocked_at=coalesce(execution_blocked_at,clock_timestamp()),
execution_blocked_run_id=coalesce(execution_blocked_run_id,#{run}),execution_block_reason=coalesce(execution_block_reason,#{reason}),updated_at=clock_timestamp()
where tenant_id=#{key.scope.tenantId} and source_app_id=#{key.scope.sourceAppId}
and requested_by_type=#{key.principalType} and requested_by_id=#{key.principalId}
and thread_id=#{key.threadId} and agent_release_id=#{key.agentReleaseId} and (active_run_id=#{run} or active_run_id is null)
""")
    int blockExecution(
            @Param("key") AgentSessionKey key,
            @Param("run") Long run,
            @Param("reason") String reason);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
select id from agent_scope_session where tenant_id=#{key.scope.tenantId} and source_app_id=#{key.scope.sourceAppId}
and requested_by_type=#{key.principalType} and requested_by_id=#{key.principalId}
and thread_id=#{key.threadId} and agent_release_id=#{key.agentReleaseId} for update
""")
    Long lockSession(@Param("key") AgentSessionKey key);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
select exists(select 1 from agent_scope_session where tenant_id=#{key.scope.tenantId} and source_app_id=#{key.scope.sourceAppId}
and requested_by_type=#{key.principalType} and requested_by_id=#{key.principalId}
and thread_id=#{key.threadId} and agent_release_id=#{key.agentReleaseId} and invalidated_at is not null)
""")
    boolean invalidated(@Param("key") AgentSessionKey key);

    @Update(
            """
update agent_scope_session set fence=fence+1,active_run_id=null,async_job_id=null,lease_until=null,updated_at=clock_timestamp()
where tenant_id=#{key.scope.tenantId} and source_app_id=#{key.scope.sourceAppId}
and requested_by_type=#{key.principalType} and requested_by_id=#{key.principalId}
and thread_id=#{key.threadId} and agent_release_id=#{key.agentReleaseId} and active_run_id=#{run}
""")
    int revoke(@Param("key") AgentSessionKey key, @Param("run") Long run);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            value =
                    """
insert into agent_scope_session(id, tenant_id, source_app_id, requested_by_type, requested_by_id,
    thread_id, agent_release_id, active_run_id, async_job_id, fence, lease_until, created_at, updated_at)
select #{id}, r.tenant_id, r.source_app_id, r.principal_type, r.principal_id,
    r.thread_id, r.agent_release_id, r.id, r.async_job_id, 1,
    clock_timestamp() + #{ttlMillis} * interval '1 millisecond', clock_timestamp(), clock_timestamp()
from agent_run r
where r.id = #{runId} and r.async_job_id = #{asyncJobId}
  and r.tenant_id = #{key.scope.tenantId} and r.source_app_id = #{key.scope.sourceAppId}
  and r.principal_type = #{key.principalType} and r.principal_id = #{key.principalId}
  and r.thread_id = #{key.threadId} and r.agent_release_id = #{key.agentReleaseId}
  and r.status in ('QUEUED', 'RUNNING', 'WAITING_APPROVAL')
  and r.deadline_at > clock_timestamp()
on conflict(tenant_id,source_app_id,requested_by_type,requested_by_id,thread_id,agent_release_id)
do update set active_run_id = excluded.active_run_id, async_job_id = excluded.async_job_id,
    fence = agent_scope_session.fence + 1, lease_until = excluded.lease_until,
    updated_at = clock_timestamp()
where agent_scope_session.invalidated_at is null and agent_scope_session.execution_blocked_at is null
  and (agent_scope_session.active_run_id is null or agent_scope_session.lease_until <= clock_timestamp())
returning id, fence, lease_until
""",
            affectData = true)
    AgentSessionLeaseRow claim(
            @Param("id") Long id,
            @Param("key") AgentSessionKey key,
            @Param("runId") Long runId,
            @Param("asyncJobId") Long asyncJobId,
            @Param("ttlMillis") long ttlMillis);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
select id, fence, lease_until from agent_scope_session
where id = #{lease.sessionId} and tenant_id = #{lease.key.scope.tenantId}
  and source_app_id = #{lease.key.scope.sourceAppId}
  and requested_by_type = #{lease.key.principalType} and requested_by_id = #{lease.key.principalId}
  and thread_id = #{lease.key.threadId} and agent_release_id = #{lease.key.agentReleaseId}
  and active_run_id = #{lease.runId} and async_job_id = #{lease.asyncJobId}
  and fence = #{lease.fence} and invalidated_at is null and execution_blocked_at is null and lease_until > clock_timestamp()
for update
""")
    AgentSessionLeaseRow lockActive(@Param("lease") AgentSessionLease lease);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
select exists(select 1 from agent_scope_session where id = #{lease.sessionId} and tenant_id = #{lease.key.scope.tenantId}
  and source_app_id = #{lease.key.scope.sourceAppId}
  and requested_by_type = #{lease.key.principalType} and requested_by_id = #{lease.key.principalId}
  and thread_id = #{lease.key.threadId} and agent_release_id = #{lease.key.agentReleaseId}
  and active_run_id = #{lease.runId} and async_job_id = #{lease.asyncJobId}
  and fence = #{lease.fence} and invalidated_at is null and execution_blocked_at is null
    and lease_until > clock_timestamp())
""")
    boolean isActive(@Param("lease") AgentSessionLease lease);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            value =
                    """
update agent_scope_session set lease_until = clock_timestamp() + #{ttlMillis} * interval '1 millisecond',
    updated_at = clock_timestamp()
where id = #{lease.sessionId} and tenant_id = #{lease.key.scope.tenantId}
  and source_app_id = #{lease.key.scope.sourceAppId}
  and requested_by_type = #{lease.key.principalType} and requested_by_id = #{lease.key.principalId}
  and thread_id = #{lease.key.threadId} and agent_release_id = #{lease.key.agentReleaseId}
  and active_run_id = #{lease.runId} and async_job_id = #{lease.asyncJobId}
  and fence = #{lease.fence} and invalidated_at is null and execution_blocked_at is null and lease_until > clock_timestamp()
returning id, fence, lease_until
""",
            affectData = true)
    AgentSessionLeaseRow renew(
            @Param("lease") AgentSessionLease lease, @Param("ttlMillis") long ttlMillis);

    @Update(
            """
update agent_scope_session set active_run_id = null, async_job_id = null,
    lease_until = null, updated_at = clock_timestamp()
where id = #{lease.sessionId} and tenant_id = #{lease.key.scope.tenantId}
  and source_app_id = #{lease.key.scope.sourceAppId}
  and requested_by_type = #{lease.key.principalType} and requested_by_id = #{lease.key.principalId}
  and thread_id = #{lease.key.threadId} and agent_release_id = #{lease.key.agentReleaseId}
  and active_run_id = #{lease.runId} and async_job_id = #{lease.asyncJobId}
  and fence = #{lease.fence} and invalidated_at is null and execution_blocked_at is null
""")
    int release(@Param("lease") AgentSessionLease lease);
}
