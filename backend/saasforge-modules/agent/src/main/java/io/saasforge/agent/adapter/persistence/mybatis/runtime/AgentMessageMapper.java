package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.port.runtime.AgentMessageRepository;
import io.saasforge.security.PrincipalType;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

@Mapper
public interface AgentMessageMapper extends BaseMapper<AgentMessageEntity> {

    String MESSAGE = """
            select m.id,
                   m.tenant_id,
                   m.source_app_id,
                   m.thread_id,
                   m.run_id,
                   m.sequence_no,
                   m.role,
                   m.content_payload,
                   m.content_digest,
                   m.content_retention_expires_at,
                   m.content_redacted_at,
                   m.data_classification,
                   m.safe_summary,
                   m.created_by_type,
                   m.created_by_id,
                   m.created_at,
                   m.updated_at
            from agent_message m
            """;

    String RECENT_BEFORE = """
            where m.tenant_id = #{tenantId}
              and m.source_app_id = #{sourceAppId}
              and m.thread_id = #{threadId}
              and m.sequence_no < #{beforeSequenceExclusive}
            order by m.sequence_no desc
            limit #{limit}
            """;

    @Select(MESSAGE + """
            where m.id = #{messageId}
              and m.tenant_id = #{tenantId}
              and m.source_app_id = #{sourceAppId}
            """)
    @Results(id = "agentMessageMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "source_app_id", property = "sourceAppId"),
            @Result(column = "thread_id", property = "threadId"),
            @Result(column = "run_id", property = "runId"),
            @Result(column = "sequence_no", property = "sequenceNo"),
            @Result(column = "role", property = "role"),
            @Result(column = "content_payload", property = "contentPayload"),
            @Result(column = "content_digest", property = "contentDigest"),
            @Result(column = "content_retention_expires_at", property = "contentRetentionExpiresAt"),
            @Result(column = "content_redacted_at", property = "contentRedactedAt"),
            @Result(column = "data_classification", property = "dataClassification"),
            @Result(column = "safe_summary", property = "safeSummary"),
            @Result(column = "created_by_type", property = "createdByType"),
            @Result(column = "created_by_id", property = "createdById"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt")
    })
    AgentMessageEntity selectByIdScope(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("messageId") Long messageId
    );

    String MESSAGE_IDS = """
              and m.id in
              <foreach collection="messageIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            """;

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select m.id, m.content_payload, m.content_digest
            from agent_message m
            where m.tenant_id = #{tenantId}
              and m.source_app_id = #{sourceAppId}
              and m.thread_id = #{threadId}
              and m.content_redacted_at is null
              and m.content_retention_expires_at > #{now}
              <if test="!includeAssistant">and m.role = 'USER'</if>
            """ + MESSAGE_IDS + "</script>")
    @ResultMap("agentMessageMap")
    List<AgentMessageEntity> selectAvailableContents(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("threadId") Long threadId,
            @Param("messageIds") List<Long> messageIds,
            @Param("now") Instant now,
            @Param("includeAssistant") boolean includeAssistant);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select m.id, m.content_digest, m.content_retention_expires_at
            from agent_message m
            where m.tenant_id = #{key.scope.tenantId}
              and m.source_app_id = #{key.scope.sourceAppId}
              and m.thread_id = #{key.threadId}
              and m.role = 'USER'
              and m.created_by_type = #{key.principalType}
              and m.created_by_id = #{key.principalId}
              and m.content_redacted_at is null
            """ + MESSAGE_IDS + "</script>")
    @ConstructorArgs({
        @Arg(column = "id", javaType = Long.class, id = true),
        @Arg(column = "content_digest", javaType = String.class),
        @Arg(column = "content_retention_expires_at", javaType = Instant.class)
    })
    List<AgentMessageRepository.InputSource> selectInputSources(
            @Param("key") AgentSessionKey key, @Param("messageIds") List<Long> messageIds);

    String SUMMARY = """
            select m.id, m.thread_id, m.run_id, m.sequence_no, m.role, m.data_classification,
                   m.safe_summary, m.content_retention_expires_at, m.content_redacted_at,
                   m.created_by_type, m.created_by_id, m.created_at
            from agent_message m
            """;

    @Select(SUMMARY + RECENT_BEFORE)
    @Results(id = "agentMessageSummaryMap")
    @ConstructorArgs({
        @Arg(column = "id", javaType = Long.class, id = true),
        @Arg(column = "thread_id", javaType = Long.class),
        @Arg(column = "run_id", javaType = Long.class),
        @Arg(column = "sequence_no", javaType = int.class),
        @Arg(column = "role", javaType = AgentMessageRole.class),
        @Arg(column = "data_classification", javaType = AgentDataClassification.class),
        @Arg(column = "safe_summary", javaType = String.class),
        @Arg(column = "content_retention_expires_at", javaType = Instant.class),
        @Arg(column = "content_redacted_at", javaType = Instant.class),
        @Arg(column = "created_by_type", javaType = PrincipalType.class),
        @Arg(column = "created_by_id", javaType = Long.class),
        @Arg(column = "created_at", javaType = Instant.class)
    })
    List<AgentMessageRepository.Summary> selectRecentSummaries(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("threadId") Long threadId,
            @Param("beforeSequenceExclusive") long beforeSequenceExclusive,
            @Param("limit") int limit);

    @Select(SUMMARY + """
            where m.tenant_id = #{tenantId}
              and m.source_app_id = #{sourceAppId}
              and m.thread_id = #{threadId}
              and m.id = #{messageId}
            """)
    @ResultMap("agentMessageSummaryMap")
    AgentMessageRepository.Summary selectSummaryById(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("threadId") Long threadId,
            @Param("messageId") Long messageId);
}
