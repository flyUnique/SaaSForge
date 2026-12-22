package io.saasforge.messaging.adapter.persistence.mybatis.consume;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.messaging.adapter.retention.MessagingRetentionCandidateRow;
import io.saasforge.messaging.core.MessageEnvelope;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

@Mapper
public interface MessageConsumeLogMapper extends BaseMapper<MessageConsumeLogEntity> {

    @Select("""
            select exists(select 1 from messaging_outbox_message o
                where o.execution_scope=#{frame.executionScope} and o.tenant_id=#{frame.tenantId}
                    and o.source_app_id is not distinct from #{frame.sourceAppId,jdbcType=BIGINT}
                    and o.connection_id=#{frame.target.connectionId} and o.message_id=#{frame.messageId}
                    and (o.protocol_version is distinct from 2 or o.message_key is distinct from #{frame.messageKey}
                        or o.channel_code is distinct from #{frame.channelCode} or o.broker_type is distinct from #{frame.brokerType}
                        or o.trace_id is distinct from #{frame.traceId} or o.created_at is distinct from #{frame.createdAt}
                        or o.binding_revision_id is distinct from #{frame.target.bindingRevisionId}
                        or o.connection_revision_id is distinct from #{frame.target.connectionRevisionId}
                        or o.binding_scope is distinct from #{frame.target.bindingOwner.scope}
                        or o.binding_app_id is distinct from #{frame.target.bindingOwner.appId,jdbcType=BIGINT}
                        or o.payload::text is distinct from #{frame.payload}
                        or (o.headers_payload - array(select jsonb_array_elements_text(cast(#{mutableHeaders} as jsonb))))
                            is distinct from cast(#{headers} as jsonb)))
            """)
    boolean hasConflictingOriginalOutbox(@Param("frame") MessageEnvelope envelope,@Param("headers") String headers,
            @Param("mutableHeaders") String mutableHeaders);

    @Select("""
            <script>
            SELECT consume_log_id AS resource_id, last_consumed_at AS eligible_at
            FROM messaging_consume_log
            WHERE tenant_id = #{tenantId}
              AND execution_scope = #{executionScope}
              <choose>
                  <when test="executionScope == 'APP'">AND source_app_id = #{sourceAppId}</when>
                  <otherwise>AND source_app_id IS NULL</otherwise>
              </choose>
              AND status = #{status}
              AND last_consumed_at &lt;= #{cutoff}
              <if test="cursorAt != null">
              AND (last_consumed_at, consume_log_id) &gt; (#{cursorAt}, #{cursorId})
              </if>
            ORDER BY last_consumed_at ASC, consume_log_id ASC
            LIMIT #{limit}
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "resource_id", javaType = Long.class, id = true),
            @Arg(column = "eligible_at", javaType = Instant.class)
    })
    List<MessagingRetentionCandidateRow> findRetentionCandidates(
            @Param("tenantId") Long tenantId,
            @Param("executionScope") String executionScope,
            @Param("sourceAppId") Long sourceAppId,
            @Param("status") String status,
            @Param("cutoff") Instant cutoff,
            @Param("cursorAt") Instant cursorAt,
            @Param("cursorId") Long cursorId,
            @Param("limit") int limit
    );

    @Delete("""
            <script>
            DELETE FROM messaging_consume_log
            WHERE tenant_id = #{tenantId}
              AND execution_scope = #{executionScope}
              <choose>
                  <when test="executionScope == 'APP'">AND source_app_id = #{sourceAppId}</when>
                  <otherwise>AND source_app_id IS NULL</otherwise>
              </choose>
              AND status = #{status}
              AND last_consumed_at &lt;= #{cutoff}
              AND consume_log_id IN
              <foreach collection="resourceIds" item="resourceId" open="(" separator="," close=")">
                  #{resourceId}
              </foreach>
            </script>
            """)
    int deleteTerminalBefore(
            @Param("tenantId") Long tenantId,
            @Param("executionScope") String executionScope,
            @Param("sourceAppId") Long sourceAppId,
            @Param("status") String status,
            @Param("cutoff") Instant cutoff,
            @Param("resourceIds") List<Long> resourceIds
    );
}
