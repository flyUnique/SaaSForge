package io.saasforge.audit.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

@Mapper
public interface AuditLogMapper extends BaseMapper<AuditLogEntity> {

    @Insert("""
            insert into audit_log (
                id, execution_scope, source_app_id, tenant_id, event_id, event_type, schema_version, actor_type, actor_id, actor_name, execution_reference,
                action, resource_type, resource_id, resource_code, outcome, failure_reason, occurred_at, trace_id,
                client_ip, user_agent, payload_sensitivity, payload_persistence_policy,
                retention_class, retention_until, payload_redacted_at, payload, created_at
            ) values (
                #{id}, #{executionScope}, #{sourceAppId}, #{tenantId}, #{eventId}, #{eventType}, #{schemaVersion}, #{actorType}, #{actorId}, #{actorName}, #{executionReference},
                #{action}, #{resourceType}, #{resourceId}, #{resourceCode}, #{outcome}, #{failureReason}, #{occurredAt}, #{traceId},
                #{clientIp}, #{userAgent}, #{payloadSensitivity}, #{payloadPersistencePolicy},
                #{retentionClass}, #{retentionUntil}, #{payloadRedactedAt},
                #{payload,typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler}, #{createdAt}
            ) on conflict do nothing
            """)
    int insertIgnoreDuplicateEvent(AuditLogEntity entity);

    @Select("""
            <script>
            select id from audit_log
            where tenant_id = #{tenantId} and execution_scope = #{executionScope}
              <choose>
                <when test="executionScope == 'APP'">and source_app_id = #{sourceAppId}</when>
                <otherwise>and source_app_id is null</otherwise>
              </choose>
              and retention_class = #{retentionClass}
              and id in
              <foreach collection="resourceIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> findHoldClassResourceIds(
            @Param("tenantId") Long tenantId,
            @Param("executionScope") String executionScope,
            @Param("sourceAppId") Long sourceAppId,
            @Param("retentionClass") String retentionClass,
            @Param("resourceIds") List<Long> resourceIds
    );

    @Select("""
            <script>
            select id as resource_id, retention_until as eligible_at
            from audit_log
            where tenant_id = #{tenantId}
              and execution_scope = #{executionScope}
              <choose>
                <when test="executionScope == 'APP'">and source_app_id = #{sourceAppId}</when>
                <otherwise>and source_app_id is null</otherwise>
              </choose>
              and retention_class = #{retentionClass}
              and retention_until is not null
              and retention_until &lt;= #{now}
              <if test="cursorAt != null">
              and (retention_until &gt; #{cursorAt}
                   or (retention_until = #{cursorAt} and id &gt; #{cursorId}))
              </if>
            order by retention_until, id
            limit #{limit}
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "resource_id", javaType = Long.class, id = true),
            @Arg(column = "eligible_at", javaType = Instant.class)
    })
    List<AuditRetentionCandidateRow> findRetentionDue(
            @Param("tenantId") Long tenantId,
            @Param("executionScope") String executionScope,
            @Param("sourceAppId") Long sourceAppId,
            @Param("retentionClass") String retentionClass,
            @Param("now") Instant now,
            @Param("cursorAt") Instant cursorAt,
            @Param("cursorId") Long cursorId,
            @Param("limit") int limit
    );

    @org.apache.ibatis.annotations.Delete("""
            <script>
            delete from audit_log
            where tenant_id = #{tenantId}
              and execution_scope = #{executionScope}
              <choose>
                <when test="executionScope == 'APP'">and source_app_id = #{sourceAppId}</when>
                <otherwise>and source_app_id is null</otherwise>
              </choose>
              and retention_class = #{retentionClass}
              and retention_until is not null
              and retention_until &lt;= #{now}
              and id in
              <foreach collection="resourceIds" item="resourceId" open="(" separator="," close=")">
                  #{resourceId}
              </foreach>
            </script>
            """)
    int deleteRetentionDue(
            @Param("tenantId") Long tenantId,
            @Param("executionScope") String executionScope,
            @Param("sourceAppId") Long sourceAppId,
            @Param("retentionClass") String retentionClass,
            @Param("now") Instant now,
            @Param("resourceIds") List<Long> resourceIds
    );
}
