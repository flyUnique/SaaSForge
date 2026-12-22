package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import io.saasforge.agent.core.run.AgentRunResult;
import io.saasforge.agent.core.scope.AgentRuntimeScope;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AgentRunResultMapper {
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(
            "select * from agent_run_result where tenant_id=#{scope.tenantId} and"
                    + " source_app_id=#{scope.sourceAppId} and run_id=#{run}")
    AgentRunResultEntity find(@Param("scope") AgentRuntimeScope scope, @Param("run") Long run);

    @Insert(
            """
insert into agent_run_result(id,tenant_id,source_app_id,run_id,final_message_id,model_observation_id,session_id,state_revision,
turn_id,final_digest,accepted_at,accepted_by_type,accepted_by_id,async_job_id)
values(#{r.id},#{r.scope.tenantId},#{r.scope.sourceAppId},#{r.runId},#{r.finalMessageId},#{r.modelObservationId},#{r.sessionId},
#{r.stateRevision},#{r.turnId},#{r.finalDigest},#{r.acceptedAt},#{r.acceptedByType},#{r.acceptedById},#{r.asyncJobId})
""")
    int insert(@Param("r") AgentRunResult result);
}
