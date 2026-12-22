package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.agent.core.thread.AgentMessageSequenceAllocation;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

@Mapper
public interface AgentThreadMapper extends BaseMapper<AgentThreadEntity> {

    @Insert("""
            insert into agent_thread (
                id, tenant_id, source_app_id, agent_definition_id, agent_release_id, execution_purpose,
                created_by_type, created_by_id, authentication_method, idempotency_key, request_hash,
                last_message_sequence, created_at, updated_at, version_no
            ) values (
                #{id}, #{tenantId}, #{sourceAppId}, #{agentDefinitionId}, #{agentReleaseId}, #{executionPurpose},
                #{createdByType}, #{createdById}, #{authenticationMethod}, #{idempotencyKey}, #{requestHash},
                #{lastMessageSequence}, #{createdAt}, #{updatedAt}, #{versionNo}
            )
            on conflict (tenant_id, source_app_id, created_by_type, created_by_id, idempotency_key) do nothing
            """)
    int insertIfAbsent(AgentThreadEntity thread);

    @Select("""
            select r.id from agent_run r
            where r.tenant_id = #{tenantId} and r.source_app_id = #{sourceAppId}
              and r.thread_id = #{threadId}
            order by r.created_at desc, r.id desc
            limit 1
            """)
    Long selectLatestRunId(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("threadId") Long threadId);

    @Select("""
            select t.id,
                   t.tenant_id,
                   t.source_app_id,
                   t.agent_definition_id,
                   t.agent_release_id,
                   t.execution_purpose,
                   t.created_by_type,
                   t.created_by_id,
                   t.authentication_method,
                   t.idempotency_key,
                   t.request_hash,
                   t.last_message_sequence,
                   t.created_at,
                   t.updated_at,
                   t.version_no
            from agent_thread t
            where t.id = #{threadId}
              and t.tenant_id = #{tenantId}
              and t.source_app_id = #{sourceAppId}
            """)
    @Results(id = "agentThreadMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "source_app_id", property = "sourceAppId"),
            @Result(column = "agent_definition_id", property = "agentDefinitionId"),
            @Result(column = "agent_release_id", property = "agentReleaseId"),
            @Result(column = "execution_purpose", property = "executionPurpose"),
            @Result(column = "created_by_type", property = "createdByType"),
            @Result(column = "created_by_id", property = "createdById"),
            @Result(column = "authentication_method", property = "authenticationMethod"),
            @Result(column = "idempotency_key", property = "idempotencyKey"),
            @Result(column = "request_hash", property = "requestHash"),
            @Result(column = "last_message_sequence", property = "lastMessageSequence"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo")
    })
    AgentThreadEntity selectByIdScope(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("threadId") Long threadId
    );

    @Select("""
            select t.id,
                   t.tenant_id,
                   t.source_app_id,
                   t.agent_definition_id,
                   t.agent_release_id,
                   t.execution_purpose,
                   t.created_by_type,
                   t.created_by_id,
                   t.authentication_method,
                   t.idempotency_key,
                   t.request_hash,
                   t.last_message_sequence,
                   t.created_at,
                   t.updated_at,
                   t.version_no
            from agent_thread t
            where t.id = #{threadId}
              and t.tenant_id = #{tenantId}
              and t.source_app_id = #{sourceAppId}
            for update
            """)
    @ResultMap("agentThreadMap")
    AgentThreadEntity selectByIdScopeForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("threadId") Long threadId
    );

    @Select("""
            select t.id,
                   t.tenant_id,
                   t.source_app_id,
                   t.agent_definition_id,
                   t.agent_release_id,
                   t.execution_purpose,
                   t.created_by_type,
                   t.created_by_id,
                   t.authentication_method,
                   t.idempotency_key,
                   t.request_hash,
                   t.last_message_sequence,
                   t.created_at,
                   t.updated_at,
                   t.version_no
            from agent_thread t
            where t.tenant_id = #{tenantId}
              and t.source_app_id = #{sourceAppId}
              and t.created_by_type = #{creatorType}
              and t.created_by_id = #{creatorId}
              and t.idempotency_key = #{idempotencyKey}
            order by t.id asc
            limit 1
            """)
    @ResultMap("agentThreadMap")
    AgentThreadEntity selectByCreatorAndIdempotencyKey(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("creatorType") String creatorType,
            @Param("creatorId") Long creatorId,
            @Param("idempotencyKey") String idempotencyKey
    );

    @Select("""
            <script>
            select t.id, t.tenant_id, t.source_app_id, t.agent_definition_id, t.agent_release_id,
                   t.execution_purpose,
                   t.created_by_type, t.created_by_id, t.authentication_method, t.idempotency_key,
                   t.request_hash, t.last_message_sequence, t.created_at, t.updated_at, t.version_no
            from agent_thread t
            where t.tenant_id = #{tenantId} and t.source_app_id = #{sourceAppId}
              and t.created_by_type = #{creatorType} and t.created_by_id = #{creatorId}
            <if test="beforeIdExclusive > 0">
              and t.id &lt; #{beforeIdExclusive}
            </if>
            order by t.id desc
            limit #{limit}
            </script>
            """)
    @ResultMap("agentThreadMap")
    List<AgentThreadEntity> selectByCreatorPage(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("creatorType") String creatorType,
            @Param("creatorId") Long creatorId,
            @Param("beforeIdExclusive") long beforeIdExclusive,
            @Param("limit") int limit
    );

    @Select("""
            update agent_thread
            set last_message_sequence = last_message_sequence + 1,
                updated_at = #{now},
                version_no = version_no + 1
            where id = #{threadId}
              and tenant_id = #{tenantId}
              and source_app_id = #{sourceAppId}
              and version_no = #{expectedVersionNo}
              and last_message_sequence = #{expectedLastSequence}
            returning id as thread_id, last_message_sequence, version_no
            """)
    @ConstructorArgs({
            @Arg(column = "thread_id", javaType = Long.class),
            @Arg(column = "last_message_sequence", javaType = int.class),
            @Arg(column = "version_no", javaType = long.class)
    })
    AgentMessageSequenceAllocation advanceMessageSequence(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("threadId") Long threadId,
            @Param("expectedVersionNo") long expectedVersionNo,
            @Param("expectedLastSequence") long expectedLastSequence,
            @Param("now") Instant now
    );
}
