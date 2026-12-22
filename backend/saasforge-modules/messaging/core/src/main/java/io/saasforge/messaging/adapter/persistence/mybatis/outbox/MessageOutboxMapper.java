package io.saasforge.messaging.adapter.persistence.mybatis.outbox;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import io.saasforge.messaging.adapter.retention.MessagingRetentionCandidateRow;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;

import java.time.Instant;
import java.util.List;

@Mapper
public interface MessageOutboxMapper extends BaseMapper<MessageOutboxEntity> {

    @Select("""
UPDATE messaging_outbox_message AS message
            SET status = 'SENDING',
                version_no = message.version_no + 1,
                updated_at = #{now},
                last_error = NULL
            FROM (

                SELECT outbox_id
                FROM messaging_outbox_message
                WHERE (
                    (status IN ('PENDING', 'RETRY') AND next_run_at <= #{now})
                    OR (status = 'SENDING' AND updated_at < #{staleBefore})
                )
                ORDER BY next_run_at ASC, created_at ASC
                LIMIT #{limit}
                FOR UPDATE SKIP LOCKED
            ) AS claimed
            WHERE message.outbox_id = claimed.outbox_id
            RETURNING message.outbox_id,
                      message.tenant_id,
                      message.source_app_id,
                      message.execution_scope,
                      message.message_id,
                      message.message_key,
                      message.channel_code,
                      message.broker_type,
                      message.connection_id,
                      message.connection_revision_id,
                      message.binding_revision_id,
                      message.binding_scope,
                      message.binding_app_id,
                      message.destination_payload,
                      message.headers_payload,
                      message.payload,
                      message.status,
                      message.attempts,
                      message.max_attempts,
                      message.next_run_at,
                      message.sent_at,
                      message.last_error,
                      message.trace_id,
                      message.version_no,
                      message.created_at,
                      message.updated_at
            """)
    @Results(id = "messageOutboxClaimMap", value = {
            @Result(column = "outbox_id", property = "outboxId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "source_app_id", property = "sourceAppId"),
            @Result(column = "execution_scope", property = "executionScope"),
            @Result(column = "message_id", property = "messageId"),
            @Result(column = "message_key", property = "messageKey"),
            @Result(column = "channel_code", property = "channelCode"),
            @Result(column = "broker_type", property = "brokerType"),
            @Result(column = "connection_id", property = "connectionId"),
            @Result(column = "connection_revision_id", property = "connectionRevisionId"),
            @Result(column = "binding_revision_id", property = "bindingRevisionId"),
            @Result(column = "binding_scope", property = "bindingScope"),
            @Result(column = "binding_app_id", property = "bindingAppId"),
            @Result(column = "destination_payload", property = "destinationPayload", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "headers_payload", property = "headersPayload", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "payload", property = "payload", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "status", property = "status"),
            @Result(column = "attempts", property = "attempts"),
            @Result(column = "max_attempts", property = "maxAttempts"),
            @Result(column = "next_run_at", property = "nextRunAt"),
            @Result(column = "sent_at", property = "sentAt"),
            @Result(column = "last_error", property = "lastError"),
            @Result(column = "trace_id", property = "traceId"),
            @Result(column = "version_no", property = "versionNo"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt")
    })
    List<MessageOutboxEntity> claimRunnable(
            @Param("now") Instant now,
            @Param("staleBefore") Instant staleBefore,
            @Param("limit") int limit
    );

    @Select("""
UPDATE messaging_outbox_message AS message
            SET status = 'SENDING',
                version_no = message.version_no + 1,
                updated_at = #{now},
                last_error = NULL
            FROM (

                SELECT outbox_id
                FROM messaging_outbox_message
                WHERE outbox_id = #{outboxId}
                  AND (
                    (status IN ('PENDING', 'RETRY') AND next_run_at <= #{now})
                    OR (status = 'SENDING' AND updated_at < #{staleBefore})
                  )
                FOR UPDATE SKIP LOCKED
            ) AS claimed
            WHERE message.outbox_id = claimed.outbox_id
            RETURNING message.outbox_id,
                      message.tenant_id,
                      message.source_app_id,
                      message.execution_scope,
                      message.message_id,
                      message.message_key,
                      message.channel_code,
                      message.broker_type,
                      message.connection_id,
                      message.connection_revision_id,
                      message.binding_revision_id,
                      message.binding_scope,
                      message.binding_app_id,
                      message.destination_payload,
                      message.headers_payload,
                      message.payload,
                      message.status,
                      message.attempts,
                      message.max_attempts,
                      message.next_run_at,
                      message.sent_at,
                      message.last_error,
                      message.trace_id,
                      message.version_no,
                      message.created_at,
                      message.updated_at
            """)
    @ResultMap("messageOutboxClaimMap")
    MessageOutboxEntity claimById(
            @Param("outboxId") Long outboxId,
            @Param("now") Instant now,
            @Param("staleBefore") Instant staleBefore
    );

    @Select("""
            <script>
            SELECT outbox_id AS resource_id, updated_at AS eligible_at
            FROM messaging_outbox_message
            WHERE tenant_id = #{tenantId}
              AND execution_scope = #{executionScope}
              <choose>
                  <when test="executionScope == 'APP'">AND source_app_id = #{sourceAppId}</when>
                  <otherwise>AND source_app_id IS NULL</otherwise>
              </choose>
              AND status = #{status}
              AND updated_at &lt;= #{cutoff}
              <if test="cursorAt != null">
              AND (updated_at, outbox_id) &gt; (#{cursorAt}, #{cursorId})
              </if>
            ORDER BY updated_at ASC, outbox_id ASC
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
            DELETE FROM messaging_outbox_message
            WHERE tenant_id = #{tenantId}
              AND execution_scope = #{executionScope}
              <choose>
                  <when test="executionScope == 'APP'">AND source_app_id = #{sourceAppId}</when>
                  <otherwise>AND source_app_id IS NULL</otherwise>
              </choose>
              AND status = #{status}
              AND updated_at &lt;= #{cutoff}
              AND outbox_id IN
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
