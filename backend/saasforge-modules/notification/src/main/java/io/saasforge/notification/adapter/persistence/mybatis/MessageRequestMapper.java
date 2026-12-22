package io.saasforge.notification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.notification.adapter.retention.NotificationRetentionCandidateRow;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface MessageRequestMapper extends BaseMapper<MessageRequestEntity> {

    @Select("""
            select id from message_request
            where tenant_id=#{tenantId} and source_app_id=#{sourceAppId} and id=#{requestId}
            for update
            """)
    Long lockRequestForDeliveryRecovery(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("requestId") Long requestId);

    @Select("""
            select id, tenant_id, source_app_id, variable_snapshot::text as variable_snapshot,
              (variable_snapshot->>'__notificationSecretExpiresAt')::timestamptz as expires_at
            from message_request where jsonb_exists(variable_snapshot, '__notificationSecretExpiresAt')
              and (message_type='VERIFICATION' or source_event_type in ('verification.sms-code-requested','verification.email-code-requested'))
            order by id limit #{limit} for update
            """)
    @ConstructorArgs({@Arg(column="id", javaType=Long.class, id=true), @Arg(column="tenant_id", javaType=Long.class),
            @Arg(column="source_app_id", javaType=Long.class), @Arg(column="variable_snapshot", javaType=String.class),
            @Arg(column="expires_at", javaType=Instant.class)})
    List<LegacyNotificationSecretRequest> lockLegacySecretRequests(@Param("limit") int limit);

    @Update("""
            update message_request set variable_snapshot=cast(#{snapshot} as jsonb), version_no=version_no+1
            where tenant_id=#{tenantId} and source_app_id=#{appId} and id=#{id}
              and jsonb_exists(variable_snapshot, '__notificationSecretExpiresAt')
            """)
    int sealLegacySecretRequest(@Param("tenantId") Long tenantId, @Param("appId") Long appId,
            @Param("id") Long id, @Param("snapshot") String snapshot);

    @Select("""
            select id as resource_id, tenant_id, source_app_id
            from message_request
            where coalesce((variable_snapshot->'notificationSecret'->>'expiresAt')::timestamptz,
                    (variable_snapshot->>'__notificationSecretExpiresAt')::timestamptz) <= #{now}
            order by coalesce((variable_snapshot->'notificationSecret'->>'expiresAt')::timestamptz,
                    (variable_snapshot->>'__notificationSecretExpiresAt')::timestamptz), id
            limit #{limit}
            """)
    @ConstructorArgs({
            @Arg(column = "resource_id", javaType = Long.class, id = true),
            @Arg(column = "tenant_id", javaType = Long.class),
            @Arg(column = "source_app_id", javaType = Long.class)
    })
    List<NotificationSecretCandidateRow> findPlatformDueSecrets(@Param("now") Instant now, @Param("limit") int limit);

    @Select("""
            <script>
            select id from message_request where tenant_id = #{tenantId} and source_app_id = #{sourceAppId}
              and coalesce((variable_snapshot->'notificationSecret'->>'expiresAt')::timestamptz,
                           (variable_snapshot->>'__notificationSecretExpiresAt')::timestamptz) &lt;= #{now}
              and id in <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            order by id for update
            </script>
            """)
    List<Long> lockDueSecretRequests(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("now") Instant now, @Param("ids") List<Long> ids);

    @Update("""
            <script>
            update message_request set variable_snapshot = '{"notificationSecretErased":true}'::jsonb,
                content_redacted_at = #{now}, version_no = version_no + 1
            where tenant_id = #{tenantId} and source_app_id = #{sourceAppId}
              and coalesce((variable_snapshot->'notificationSecret'->>'expiresAt')::timestamptz,
                           (variable_snapshot->>'__notificationSecretExpiresAt')::timestamptz) &lt;= #{now}
              and id in <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    int clearExpiredSecrets(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("now") Instant now, @Param("ids") List<Long> ids);

    @Insert("""
            insert into message_request (
                id, tenant_id, source_app_id, request_source, source_event_id, source_event_type, rule_id,
                message_type, biz_type, biz_id, idempotency_key, status,
                retention_class, retention_until, content_redacted_at, variable_snapshot,
                recipient_snapshot, trace_id, created_by_type, created_by_id, execution_reference, created_at,
                updated_at, version_no, rule_revision_id, mq_binding_code
            ) values (
                #{id}, #{tenantId}, #{sourceAppId}, #{requestSource}, #{sourceEventId}, #{sourceEventType}, #{ruleId},
                #{messageType}, #{bizType}, #{bizId}, #{idempotencyKey}, #{status},
                #{retentionClass}, #{retentionUntil}, #{contentRedactedAt},
                cast(#{variableSnapshot} as jsonb), cast(#{recipientSnapshot} as jsonb),
                #{traceId}, #{createdByType}, #{createdById}, #{executionReference}, #{createdAt}, #{updatedAt}, #{versionNo},
                #{ruleRevisionId}, #{mqBindingCode}
            ) on conflict (tenant_id, source_app_id, idempotency_key) do nothing
            """)
    int insertIfAbsent(MessageRequestEntity entity);

    @Select("""
            <script>
            select request.id as resource_id, request.updated_at as eligible_at
            from message_request request
            where request.tenant_id = #{tenantId}
              and request.source_app_id = #{sourceAppId}
              and request.retention_class = #{retentionClass}
              and request.status in ('COMPLETED', 'PARTIAL_FAILED', 'FAILED', 'CANCELLED')
              and not exists (
                  select 1 from notification_http_delivery http left join async_job job
                    on job.job_id=http.active_job_id and job.tenant_id=http.tenant_id and job.source_app_id=http.source_app_id and job.execution_scope='APP'
                  where http.source_app_id=request.source_app_id and http.tenant_id=request.tenant_id and http.request_id=request.id
                    and (job.job_id is null or job.status not in ('SUCCEEDED','FAILED','TIMEOUT','CANCELLED')
                      or exists (select 1 from notification_http_attempt call
                        where call.source_app_id=http.source_app_id and call.tenant_id=http.tenant_id and call.binding_id=http.id
                          and call.phase not in ('PUBLISHED','NOT_SENT')))
              )
              and request.updated_at &lt;= #{cutoff}
              and not exists (
                    select 1
                    from message_delivery delivery
                    where delivery.tenant_id = request.tenant_id
                      and delivery.request_id = request.id
                      and (
                            delivery.status not in ('SENT', 'DELIVERED', 'READ', 'FAILED', 'CANCELLED', 'SUPPRESSED')
                            or delivery.updated_at &gt; #{cutoff}
                      )
              )
              <if test="cursorAt != null">
              and (request.updated_at, request.id) &gt; (#{cursorAt}, #{cursorId})
              </if>
            order by request.updated_at, request.id
            limit #{limit}
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "resource_id", javaType = Long.class, id = true),
            @Arg(column = "eligible_at", javaType = Instant.class)
    })
    List<NotificationRetentionCandidateRow> findDueByClass(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("retentionClass") String retentionClass,
            @Param("cutoff") Instant cutoff,
            @Param("cursorAt") Instant cursorAt,
            @Param("cursorId") Long cursorId,
            @Param("limit") int limit
    );

    @Select("""
            <script>
            select request.id as resource_id, request.retention_until as eligible_at
            from message_request request
            where request.tenant_id = #{tenantId}
              and request.source_app_id = #{sourceAppId}
              and request.retention_class = 'REGULATED'
              and request.retention_until is not null
              and request.retention_until &lt;= #{now}
              and request.status in ('COMPLETED', 'PARTIAL_FAILED', 'FAILED', 'CANCELLED')
              and not exists (
                  select 1 from notification_http_delivery http left join async_job job
                    on job.job_id=http.active_job_id and job.tenant_id=http.tenant_id and job.source_app_id=http.source_app_id and job.execution_scope='APP'
                  where http.source_app_id=request.source_app_id and http.tenant_id=request.tenant_id and http.request_id=request.id
                    and (job.job_id is null or job.status not in ('SUCCEEDED','FAILED','TIMEOUT','CANCELLED')
                      or exists (select 1 from notification_http_attempt call
                        where call.source_app_id=http.source_app_id and call.tenant_id=http.tenant_id and call.binding_id=http.id
                          and call.phase not in ('PUBLISHED','NOT_SENT')))
              )
              and not exists (
                    select 1
                    from message_delivery delivery
                    where delivery.tenant_id = request.tenant_id
                      and delivery.request_id = request.id
                      and delivery.status not in ('SENT', 'DELIVERED', 'READ', 'FAILED', 'CANCELLED', 'SUPPRESSED')
              )
              <if test="cursorAt != null">
              and (request.retention_until, request.id) &gt; (#{cursorAt}, #{cursorId})
              </if>
            order by request.retention_until, request.id
            limit #{limit}
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "resource_id", javaType = Long.class, id = true),
            @Arg(column = "eligible_at", javaType = Instant.class)
    })
    List<NotificationRetentionCandidateRow> findDueRegulated(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("now") Instant now,
            @Param("cursorAt") Instant cursorAt,
            @Param("cursorId") Long cursorId,
            @Param("limit") int limit
    );

    @Select("""
            <script>
            select request.id
            from message_request request
            where request.tenant_id = #{tenantId}
              and request.source_app_id = #{sourceAppId}
              and request.retention_class = #{retentionClass}
              and request.status in ('COMPLETED', 'PARTIAL_FAILED', 'FAILED', 'CANCELLED')
              and not exists (
                  select 1 from notification_http_delivery http left join async_job job
                    on job.job_id=http.active_job_id and job.tenant_id=http.tenant_id and job.source_app_id=http.source_app_id and job.execution_scope='APP'
                  where http.source_app_id=request.source_app_id and http.tenant_id=request.tenant_id and http.request_id=request.id
                    and (job.job_id is null or job.status not in ('SUCCEEDED','FAILED','TIMEOUT','CANCELLED')
                      or exists (select 1 from notification_http_attempt call
                        where call.source_app_id=http.source_app_id and call.tenant_id=http.tenant_id and call.binding_id=http.id
                          and call.phase not in ('PUBLISHED','NOT_SENT')))
              )
              <choose>
                <when test="regulated">
                  and request.retention_until is not null
                  and request.retention_until &lt;= #{cutoff}
                </when>
                <otherwise>
                  and request.updated_at &lt;= #{cutoff}
                </otherwise>
              </choose>
              and not exists (
                    select 1
                    from message_delivery delivery
                    where delivery.tenant_id = request.tenant_id
                      and delivery.request_id = request.id
                      and (
                            delivery.status not in ('SENT', 'DELIVERED', 'READ', 'FAILED', 'CANCELLED', 'SUPPRESSED')
                            or delivery.updated_at &gt; #{cutoff}
                      )
              )
              and request.id in
              <foreach collection="requestIds" item="requestId" open="(" separator="," close=")">
                  #{requestId}
              </foreach>
            order by request.id
            for update
            </script>
            """)
    List<Long> lockDueRequests(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("retentionClass") String retentionClass,
            @Param("cutoff") Instant cutoff,
            @Param("regulated") boolean regulated,
            @Param("requestIds") List<Long> requestIds
    );

    @Delete("""
            <script>
            delete from message_request request
            where request.tenant_id = #{tenantId}
              and request.source_app_id = #{sourceAppId}
              and request.status in ('COMPLETED', 'PARTIAL_FAILED', 'FAILED', 'CANCELLED')
              and not exists (
                  select 1 from notification_http_delivery http left join async_job job
                    on job.job_id=http.active_job_id and job.tenant_id=http.tenant_id and job.source_app_id=http.source_app_id and job.execution_scope='APP'
                  where http.source_app_id=request.source_app_id and http.tenant_id=request.tenant_id and http.request_id=request.id
                    and (job.job_id is null or job.status not in ('SUCCEEDED','FAILED','TIMEOUT','CANCELLED')
                      or exists (select 1 from notification_http_attempt call
                        where call.source_app_id=http.source_app_id and call.tenant_id=http.tenant_id and call.binding_id=http.id
                          and call.phase not in ('PUBLISHED','NOT_SENT')))
              )
              and (
                    (request.retention_class in ('OPERATIONAL', 'SECURITY') and request.updated_at &lt;= #{cutoff})
                    or (request.retention_class = 'REGULATED'
                        and request.retention_until is not null
                        and request.retention_until &lt;= #{cutoff})
              )
              and not exists (
                    select 1
                    from message_delivery delivery
                    where delivery.tenant_id = request.tenant_id
                      and delivery.request_id = request.id
              )
              and request.id in
              <foreach collection="requestIds" item="requestId" open="(" separator="," close=")">
                  #{requestId}
              </foreach>
            </script>
            """)
    int deleteTerminalByIds(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("cutoff") Instant cutoff,
            @Param("requestIds") List<Long> requestIds
    );
}
