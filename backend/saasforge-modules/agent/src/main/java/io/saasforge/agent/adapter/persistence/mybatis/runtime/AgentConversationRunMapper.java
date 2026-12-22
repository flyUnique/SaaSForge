package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.runtime.AgentConversationRunReader;
import java.util.List;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AgentConversationRunMapper {
    String TURN_COLUMNS = """
            select r.id as run_id, r.input_message_id, accepted.final_message_id,
                   r.status, r.terminal_reason_code
            """;

    String RESULT_JOIN = """
            left join agent_run_result accepted on accepted.tenant_id = r.tenant_id
                and accepted.source_app_id = r.source_app_id and accepted.run_id = r.id
            """;

    @Select(TURN_COLUMNS + """
            from agent_message input
            join agent_run r on r.tenant_id = input.tenant_id and r.source_app_id = input.source_app_id
                and r.thread_id = input.thread_id and r.input_message_id = input.id
            """ + RESULT_JOIN + """
            where input.tenant_id = #{scope.tenantId} and input.source_app_id = #{scope.sourceAppId}
              and input.thread_id = #{threadId} and input.role = 'USER' and input.sequence_no < #{before}
            order by input.sequence_no desc, r.id desc
            limit 1
            """)
    @Results(id = "conversationTurn")
    @ConstructorArgs({
        @Arg(column = "run_id", javaType = Long.class, id = true),
        @Arg(column = "input_message_id", javaType = Long.class),
        @Arg(column = "final_message_id", javaType = Long.class),
        @Arg(column = "status", javaType = AgentRunStatus.class),
        @Arg(column = "terminal_reason_code", javaType = String.class)
    })
    AgentConversationRunReader.Turn latest(
            @Param("scope") AgentRuntimeScope scope, @Param("threadId") Long threadId,
            @Param("before") long beforeSequence);

    @Select("<script>" + TURN_COLUMNS + "from agent_run r\n" + RESULT_JOIN + """
            where r.tenant_id = #{scope.tenantId} and r.source_app_id = #{scope.sourceAppId}
              and r.thread_id = #{threadId}
              and (r.input_message_id in
                   <foreach collection="messageIds" item="messageId" open="(" separator="," close=")">
                       #{messageId}
                   </foreach>
                   <if test="!outputRunIds.isEmpty()">
                       or r.id in
                       <foreach collection="outputRunIds" item="runId" open="(" separator="," close=")">
                           #{runId}
                       </foreach>
                   </if>)
            order by r.id
            </script>
            """)
    @ResultMap("conversationTurn")
    List<AgentConversationRunReader.Turn> forMessages(
            @Param("scope") AgentRuntimeScope scope, @Param("threadId") Long threadId,
            @Param("messageIds") List<Long> messageIds, @Param("outputRunIds") List<Long> outputRunIds);
}
