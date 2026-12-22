package io.saasforge.agent.adapter.persistence.mybatis.session;

import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.session.AgentSessionLease;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface AgentSessionSourceMapper {
    // A pause is an irreversible boundary for a previously derived session. Also
    // cover a queued run that started before the pause but acquired its lease later.
    String DIRECTORY_UNAVAILABLE = """
            select exists (
                select 1 from agent_scope_session s
                join agent_release r on r.app_id=s.source_app_id and r.id=s.agent_release_id
                    and (r.tenant_id is null or r.tenant_id=s.tenant_id)
                left join agent_run a on a.source_app_id=s.source_app_id and a.tenant_id=s.tenant_id
                    and a.id=s.active_run_id and a.agent_release_id=s.agent_release_id and a.thread_id=s.thread_id
                where s.tenant_id=#{key.scope.tenantId} and s.source_app_id=#{key.scope.sourceAppId}
                  and s.requested_by_type=#{key.principalType} and s.requested_by_id=#{key.principalId}
                  and s.thread_id=#{key.threadId} and s.agent_release_id=#{key.agentReleaseId}
                  and not agent_directory_admit(s.source_app_id,s.tenant_id,'DEFINITION',s.agent_release_id,
                                               #{lockRows},least(s.created_at,a.created_at),null))
            """;

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(DIRECTORY_UNAVAILABLE)
    boolean directoryUnavailable(@Param("key") AgentSessionKey key, @Param("lockRows") boolean lockRows);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
select id from agent_scope_session where tenant_id=#{key.scope.tenantId} and source_app_id=#{key.scope.sourceAppId}
 and requested_by_type=#{key.principalType} and requested_by_id=#{key.principalId}
 and thread_id=#{key.threadId} and agent_release_id=#{key.agentReleaseId} and invalidated_at is null for update
""")
    Long lock(@Param("key") AgentSessionKey key);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
select exists(select 1 from agent_scope_session where tenant_id=#{key.scope.tenantId} and source_app_id=#{key.scope.sourceAppId}
 and requested_by_type=#{key.principalType} and requested_by_id=#{key.principalId}
 and thread_id=#{key.threadId} and agent_release_id=#{key.agentReleaseId} and invalidated_at is null)
""")
    boolean readable(@Param("key") AgentSessionKey key);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
select d.source_kind as kind,d.source_id as id,d.source_version as version,d.expires_at
from agent_scope_source_dependency d
where d.session_id in (select id from agent_scope_session where tenant_id=#{key.scope.tenantId} and source_app_id=#{key.scope.sourceAppId}
 and requested_by_type=#{key.principalType} and requested_by_id=#{key.principalId}
 and thread_id=#{key.threadId} and agent_release_id=#{key.agentReleaseId})
 and d.tenant_id=#{key.scope.tenantId} and d.source_app_id=#{key.scope.sourceAppId}
 and d.target_kind='SESSION' order by d.id limit 4097
""")
    List<AgentSourceReference> find(@Param("key") AgentSessionKey key);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Insert(
            """
insert into agent_scope_source_dependency(id,tenant_id,source_app_id,session_id,target_kind,target_id,
 source_kind,source_id,source_version,run_id,occurred_at,expires_at)
values(#{id},#{lease.key.scope.tenantId},#{lease.key.scope.sourceAppId},#{lease.sessionId},'SESSION',#{lease.sessionId},
 #{source.kind},#{source.id},#{source.version},#{lease.runId},clock_timestamp(),#{source.expiresAt})
on conflict(tenant_id,source_app_id,session_id,target_kind,target_id,source_kind,source_id,source_version)
do update set expires_at=least(agent_scope_source_dependency.expires_at,excluded.expires_at)
""")
    int append(
            @Param("id") Long id,
            @Param("lease") AgentSessionLease lease,
            @Param("source") AgentSourceReference source);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Update(
            """
update agent_scope_session set invalidated_at=coalesce(invalidated_at,clock_timestamp()),
 fence=fence+1,active_run_id=null,async_job_id=null,lease_until=null,updated_at=clock_timestamp()
where tenant_id=#{key.scope.tenantId} and source_app_id=#{key.scope.sourceAppId}
 and requested_by_type=#{key.principalType} and requested_by_id=#{key.principalId}
 and thread_id=#{key.threadId} and agent_release_id=#{key.agentReleaseId} and invalidated_at is null
""")
    int invalidate(@Param("key") AgentSessionKey key);



    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Update(
            """
update agent_scope_session_state set expires_at=least(expires_at,(select min(d.expires_at) from agent_scope_source_dependency d
 where d.tenant_id=#{key.scope.tenantId} and d.source_app_id=#{key.scope.sourceAppId} and d.session_id=agent_scope_session_state.session_id))
 where tenant_id=#{key.scope.tenantId} and source_app_id=#{key.scope.sourceAppId}
 and session_id in (select id from agent_scope_session where tenant_id=#{key.scope.tenantId} and source_app_id=#{key.scope.sourceAppId}
 and requested_by_type=#{key.principalType} and requested_by_id=#{key.principalId}
 and thread_id=#{key.threadId} and agent_release_id=#{key.agentReleaseId})
""")
    int boundStateExpiry(@Param("key") AgentSessionKey key);



    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Update(
            """
update agent_scope_workspace_entry set expires_at=least(expires_at,(select min(d.expires_at) from agent_scope_source_dependency d
 where d.tenant_id=#{key.scope.tenantId} and d.source_app_id=#{key.scope.sourceAppId} and d.session_id=agent_scope_workspace_entry.session_id))
 where tenant_id=#{key.scope.tenantId} and source_app_id=#{key.scope.sourceAppId}
 and session_id in (select id from agent_scope_session where tenant_id=#{key.scope.tenantId} and source_app_id=#{key.scope.sourceAppId}
 and requested_by_type=#{key.principalType} and requested_by_id=#{key.principalId}
 and thread_id=#{key.threadId} and agent_release_id=#{key.agentReleaseId})
""")
    int boundWorkspaceExpiry(@Param("key") AgentSessionKey key);


}
