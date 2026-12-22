package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AgentRunStepMapper extends BaseMapper<AgentRunStepEntity> {

    @Options(useCache=false,flushCache=Options.FlushCachePolicy.TRUE)
    @Select("select coalesce(max(step_no),0)+1 from agent_run_step where tenant_id=#{tenantId} and source_app_id=#{appId} and run_id=#{runId}")
    int nextObservationNumber(@Param("tenantId") Long tenantId,@Param("appId") Long appId,@Param("runId") Long runId);


    @Select("""
            select s.id,
                   s.tenant_id,
                   s.source_app_id,
                   s.run_id,
                   s.step_no,
                   s.step_type,
                   s.status,
                   s.idempotency_key,
                   s.input_ref,
                   s.input_digest,
                   s.output_ref,
                   s.output_digest,
                   s.safe_summary::text as safe_summary,
                   s.started_at,
                   s.finished_at,
                   s.terminal_reason_code,
                   s.created_at,
                   s.updated_at,
                   s.version_no
            from agent_run_step s
            where s.id = #{stepId}
              and s.tenant_id = #{tenantId}
              and s.source_app_id = #{sourceAppId}
            """)
    @Results(id = "agentRunStepMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "source_app_id", property = "sourceAppId"),
            @Result(column = "run_id", property = "runId"),
            @Result(column = "step_no", property = "stepNo"),
            @Result(column = "step_type", property = "stepType"),
            @Result(column = "status", property = "status"),
            @Result(column = "idempotency_key", property = "idempotencyKey"),
            @Result(column = "input_ref", property = "inputRef"),
            @Result(column = "input_digest", property = "inputDigest"),
            @Result(column = "output_ref", property = "outputRef"),
            @Result(column = "output_digest", property = "outputDigest"),
            @Result(column = "safe_summary", property = "safeSummary", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "started_at", property = "startedAt"),
            @Result(column = "finished_at", property = "finishedAt"),
            @Result(column = "terminal_reason_code", property = "terminalReasonCode"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo")
    })
    AgentRunStepEntity selectByIdScope(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("stepId") Long stepId
    );

    @Select("""
            select s.id,
                   s.tenant_id,
                   s.source_app_id,
                   s.run_id,
                   s.step_no,
                   s.step_type,
                   s.status,
                   s.idempotency_key,
                   s.input_ref,
                   s.input_digest,
                   s.output_ref,
                   s.output_digest,
                   s.safe_summary::text as safe_summary,
                   s.started_at,
                   s.finished_at,
                   s.terminal_reason_code,
                   s.created_at,
                   s.updated_at,
                   s.version_no
            from agent_run_step s
            where s.tenant_id = #{tenantId}
              and s.source_app_id = #{sourceAppId}
              and s.run_id = #{runId}
              and s.status in ('PENDING', 'RUNNING', 'WAITING')
            order by s.step_no asc
            limit 1
            """)
    @ResultMap("agentRunStepMap")
    AgentRunStepEntity selectActiveByRunId(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId
    );

    @Select("""
            select s.id,
                   s.tenant_id,
                   s.source_app_id,
                   s.run_id,
                   s.step_no,
                   s.step_type,
                   s.status,
                   s.idempotency_key,
                   s.input_ref,
                   s.input_digest,
                   s.output_ref,
                   s.output_digest,
                   s.safe_summary::text as safe_summary,
                   s.started_at,
                   s.finished_at,
                   s.terminal_reason_code,
                   s.created_at,
                   s.updated_at,
                   s.version_no
            from agent_run_step s
            where s.tenant_id = #{tenantId}
              and s.source_app_id = #{sourceAppId}
              and s.run_id = #{runId}
              and s.step_no > #{afterStepNoExclusive}
            order by s.step_no asc
            limit #{limit}
            """)
    @ResultMap("agentRunStepMap")
    List<AgentRunStepEntity> selectByRunId(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId,
            @Param("afterStepNoExclusive") int afterStepNoExclusive,
            @Param("limit") int limit
    );

    @Update("""
            update agent_run_step
            set status = #{entity.status},
                input_ref = #{entity.inputRef,jdbcType=VARCHAR},
                input_digest = #{entity.inputDigest,jdbcType=VARCHAR},
                output_ref = #{entity.outputRef,jdbcType=VARCHAR},
                output_digest = #{entity.outputDigest,jdbcType=VARCHAR},
                safe_summary = #{entity.safeSummary,jdbcType=OTHER,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                started_at = #{entity.startedAt,jdbcType=TIMESTAMP},
                finished_at = #{entity.finishedAt,jdbcType=TIMESTAMP},
                terminal_reason_code = #{entity.terminalReasonCode,jdbcType=VARCHAR},
                updated_at = #{entity.updatedAt},
                version_no = #{entity.versionNo}
            where id = #{entity.id}
              and tenant_id = #{entity.tenantId}
              and source_app_id = #{entity.sourceAppId}
              and version_no = #{expectedVersionNo}
            """)
    int updateIfVersionMatches(
            @Param("entity") AgentRunStepEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );

    @Update("""
            update agent_run_step
            set status = 'CANCELLED',
                started_at = coalesce(started_at, #{cancelledAt}),
                finished_at = #{cancelledAt},
                terminal_reason_code = 'AGENT_STEP_CANCELLED',
                updated_at = #{cancelledAt},
                version_no = version_no + 1
            where tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and run_id = #{runId}
              and status in ('PENDING', 'RUNNING', 'WAITING')
            """)
    int cancelAllActiveForRun(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId,
            @Param("cancelledAt") Instant cancelledAt
    );
}
