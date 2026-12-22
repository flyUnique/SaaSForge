package io.saasforge.agent.adapter.persistence.mybatis.session;

import io.saasforge.agent.core.session.AgentSessionLease;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AgentScopeWorkspaceMapper extends AgentScopeContentMapper {
    @Override
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
select id, path as path, revision, fence, sdk_version, codec_version, payload, digest, expires_at, redacted_at, deleted from agent_scope_workspace_entry where tenant_id = #{lease.key.scope.tenantId} and source_app_id = #{lease.key.scope.sourceAppId} and session_id = #{lease.sessionId} and namespace = #{namespace} and path = #{path}
""")
    AgentScopeContentEntity find(
            @Param("lease") AgentSessionLease lease,
            @Param("namespace") String namespace,
            @Param("path") String path);

    @Override
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
select id, path as path, revision, fence, sdk_version, codec_version, payload, digest, expires_at, redacted_at, deleted from agent_scope_workspace_entry where tenant_id = #{lease.key.scope.tenantId} and source_app_id = #{lease.key.scope.sourceAppId} and session_id = #{lease.sessionId} and namespace = #{namespace} and deleted = false
order by path limit #{limit} offset #{offset}
""")
    List<AgentScopeContentEntity> list(
            @Param("lease") AgentSessionLease lease,
            @Param("namespace") String namespace,
            @Param("limit") int limit,
            @Param("offset") int offset);

    @Override
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            value =
                    """
insert into agent_scope_workspace_entry(id, tenant_id, source_app_id, session_id, namespace, path, revision,
    fence, turn_run_id, payload, digest,
    sdk_version, codec_version, expires_at, created_at, updated_at)
select #{entity.id}, #{lease.key.scope.tenantId}, #{lease.key.scope.sourceAppId}, #{lease.sessionId},
    #{namespace}, #{entity.path}, 1, #{lease.fence}, #{lease.runId}, #{entity.payload}, #{entity.digest},
    #{entity.sdkVersion}, #{entity.codecVersion}, least(#{entity.expiresAt}, (select min(d.expires_at) from agent_scope_source_dependency d
 where d.tenant_id=#{lease.key.scope.tenantId} and d.source_app_id=#{lease.key.scope.sourceAppId} and d.session_id=#{lease.sessionId})),
    clock_timestamp(), clock_timestamp()
where exists(select 1 from agent_scope_session l where l.id = #{lease.sessionId}
        and l.tenant_id = #{lease.key.scope.tenantId} and l.source_app_id = #{lease.key.scope.sourceAppId}
        and l.active_run_id = #{lease.runId} and l.async_job_id = #{lease.asyncJobId}
        and l.fence = #{lease.fence} and l.invalidated_at is null and l.lease_until > clock_timestamp())
  and (#{expected} in (-1, 0) or exists(select 1 from agent_scope_workspace_entry where tenant_id = #{lease.key.scope.tenantId} and source_app_id = #{lease.key.scope.sourceAppId} and session_id = #{lease.sessionId} and namespace = #{namespace} and path = #{entity.path}))
on conflict(tenant_id,source_app_id,session_id,namespace,path) do update
set revision = agent_scope_workspace_entry.revision + 1, fence = excluded.fence, turn_run_id = excluded.turn_run_id,
    payload = excluded.payload, digest = excluded.digest,
    sdk_version = excluded.sdk_version, codec_version = excluded.codec_version,
    expires_at = least(agent_scope_workspace_entry.expires_at, excluded.expires_at), deleted = false, redacted_at = null,
    updated_at = clock_timestamp()
where (#{expected} = -1 or agent_scope_workspace_entry.revision = #{expected}
    or (#{expected} = 0 and agent_scope_workspace_entry.deleted = true))
  and agent_scope_workspace_entry.expires_at > clock_timestamp() and exists(select 1 from agent_scope_session l where l.id = #{lease.sessionId}
        and l.tenant_id = #{lease.key.scope.tenantId} and l.source_app_id = #{lease.key.scope.sourceAppId}
        and l.active_run_id = #{lease.runId} and l.async_job_id = #{lease.asyncJobId}
        and l.fence = #{lease.fence} and l.invalidated_at is null and l.lease_until > clock_timestamp())
returning id, path as path, revision, fence, sdk_version, codec_version, payload, digest, expires_at, redacted_at, deleted
""",
            affectData = true)
    AgentScopeContentEntity write(
            @Param("lease") AgentSessionLease lease,
            @Param("namespace") String namespace,
            @Param("entity") AgentScopeContentEntity entity,
            @Param("expected") long expected);

    @Override
    @Update(
            """
<script>
update agent_scope_workspace_entry set deleted = true, redacted_at = clock_timestamp(),
    payload = null, revision = revision + 1,
    fence = #{lease.fence}, updated_at = clock_timestamp()
where tenant_id = #{lease.key.scope.tenantId} and source_app_id = #{lease.key.scope.sourceAppId} and session_id = #{lease.sessionId} and namespace = #{namespace} and deleted = false
  <if test="path != null">and path = #{path}</if>
  and exists(select 1 from agent_scope_session l where l.id = #{lease.sessionId}
        and l.tenant_id = #{lease.key.scope.tenantId} and l.source_app_id = #{lease.key.scope.sourceAppId}
        and l.active_run_id = #{lease.runId} and l.async_job_id = #{lease.asyncJobId}
        and l.fence = #{lease.fence} and l.invalidated_at is null and l.lease_until &gt; clock_timestamp())
</script>
""")
    int delete(
            @Param("lease") AgentSessionLease lease,
            @Param("namespace") String namespace,
            @Param("path") String path);

    @Override
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            "select coalesce(sum(octet_length(payload)),0) from agent_scope_workspace_entry"
                + " where tenant_id = #{lease.key.scope.tenantId} and source_app_id ="
                + " #{lease.key.scope.sourceAppId} and session_id = #{lease.sessionId} and deleted"
                + " = false")
    long bytes(@Param("lease") AgentSessionLease lease);

    @Override
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            "select count(*) from agent_scope_workspace_entry where tenant_id ="
                + " #{lease.key.scope.tenantId} and source_app_id = #{lease.key.scope.sourceAppId}"
                + " and session_id = #{lease.sessionId}")
    int count(@Param("lease") AgentSessionLease lease);

    @Override
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            "select exists(select 1 from agent_scope_workspace_entry where tenant_id ="
                + " #{lease.key.scope.tenantId} and source_app_id = #{lease.key.scope.sourceAppId}"
                + " and session_id = #{lease.sessionId} and deleted = false and expires_at <="
                + " clock_timestamp())")
    boolean expired(@Param("lease") AgentSessionLease lease);
}
