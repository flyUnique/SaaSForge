package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentSessionLease;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;

@Mapper
public interface AgentNativeOutputMapper {
    record Receipt(Long observationId, Long invocationId, int attemptNo) {
        public String attemptId() {
            return invocationId + ":" + attemptNo;
        }
    }

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
select s.id as observation_id,i.id as invocation_id,i.attempt_count as attempt_no
from agent_run_step s join ai_invocation i on i.tenant_id=s.tenant_id and i.source_app_id=s.source_app_id and i.idempotency_key=s.idempotency_key
where s.tenant_id=#{scope.tenantId} and s.source_app_id=#{scope.sourceAppId} and s.run_id=#{run} and s.step_type='MODEL'
and s.status='SUCCEEDED' and i.status='SUCCEEDED' and i.result_summary_payload::jsonb->>'purpose'='PRIMARY'
order by s.step_no desc limit 1
""")
    Receipt latest(@Param("scope") AgentRuntimeScope scope, @Param("run") Long run);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
select exists(select 1 from agent_run_step s join ai_invocation i
 on i.tenant_id=s.tenant_id and i.source_app_id=s.source_app_id and i.idempotency_key=s.idempotency_key
 where s.tenant_id=#{scope.tenantId} and s.source_app_id=#{scope.sourceAppId} and s.run_id=#{run}
 and s.id=#{observation} and s.step_type='MODEL' and s.status='SUCCEEDED'
 and i.id=#{invocation} and i.attempt_count=#{attempt} and i.status='SUCCEEDED'
 and i.result_summary_payload::jsonb->>'purpose'='PRIMARY'
 and not exists(select 1 from agent_run_step newer where newer.tenant_id=s.tenant_id and newer.source_app_id=s.source_app_id
 and newer.run_id=s.run_id and newer.step_type='MODEL' and newer.step_no>s.step_no))
""")
    boolean current(
            @Param("scope") AgentRuntimeScope scope,
            @Param("run") Long run,
            @Param("observation") Long observation,
            @Param("invocation") Long invocation,
            @Param("attempt") int attempt);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
select id from agent_run_event where tenant_id=#{scope.tenantId} and source_app_id=#{scope.sourceAppId} and run_id=#{run}
 and event_type=#{kind} and safe_payload->>'observationId'=#{observation} and safe_payload->>'attemptId'=#{attempt}
 and safe_payload->>'outputSequence'=#{sequence}
""")
    Long find(
            @Param("scope") AgentRuntimeScope scope,
            @Param("run") Long run,
            @Param("kind") String kind,
            @Param("observation") String observation,
            @Param("attempt") String attempt,
            @Param("sequence") String sequence);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            """
select least(#{fallback},(select min(expires_at) from agent_scope_source_dependency
 where tenant_id=#{lease.key.scope.tenantId} and source_app_id=#{lease.key.scope.sourceAppId} and session_id=#{lease.sessionId}))
""")
    Instant expiry(@Param("lease") AgentSessionLease lease, @Param("fallback") Instant fallback);
}
