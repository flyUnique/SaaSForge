package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AgentRunEventMapper extends BaseMapper<AgentRunEventEntity> {

    @Insert("""
            <script>
            insert into agent_run_event (
                id,
                tenant_id,
                source_app_id,
                run_id,
                sequence_no,
                event_type,
                run_step_id,
                tool_call_id,
                approval_id,
                safe_payload,
                created_at,
                updated_at
            )
            values
            <foreach collection="events" item="event" separator=",">
            (
                #{event.id},
                #{event.tenantId},
                #{event.sourceAppId},
                #{event.runId},
                #{event.sequenceNo},
                #{event.eventType},
                #{event.runStepId,jdbcType=BIGINT},
                #{event.toolCallId,jdbcType=BIGINT},
                #{event.approvalId,jdbcType=BIGINT},
                #{event.safePayload,jdbcType=OTHER,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler},
                #{event.createdAt},
                #{event.updatedAt}
            )
            </foreach>
            </script>
            """)
    int insertBatch(@Param("events") List<AgentRunEventEntity> events);

    @Select("""
            select e.id,
                   e.tenant_id,
                   e.source_app_id,
                   e.run_id,
                   e.sequence_no,
                   e.event_type,
                   e.run_step_id,
                   e.tool_call_id,
                   e.approval_id,
                   e.safe_payload::text as safe_payload,
                   e.created_at,
                   e.updated_at
            from agent_run_event e
            where e.tenant_id = #{tenantId}
              and e.source_app_id = #{sourceAppId}
              and e.run_id = #{runId}
              and e.sequence_no > #{afterSequence}
            order by e.sequence_no asc
            limit #{limit}
            """)
    @Results(id = "agentRunEventMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "source_app_id", property = "sourceAppId"),
            @Result(column = "run_id", property = "runId"),
            @Result(column = "sequence_no", property = "sequenceNo"),
            @Result(column = "event_type", property = "eventType"),
            @Result(column = "run_step_id", property = "runStepId"),
            @Result(column = "tool_call_id", property = "toolCallId"),
            @Result(column = "approval_id", property = "approvalId"),
            @Result(column = "safe_payload", property = "safePayload", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt")
    })
    List<AgentRunEventEntity> selectAfter(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("runId") Long runId,
            @Param("afterSequence") long afterSequence,
            @Param("limit") int limit
    );
}
