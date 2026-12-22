package io.saasforge.notification.adapter.persistence.mybatis;

import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.NotificationDeliveryRecoveryReference;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface MessageDeliveryMapper extends BaseMapper<MessageDeliveryEntity> {

    @Select("""
            select delivery.tenant_id, request.source_app_id, delivery.id as delivery_id
            from message_delivery delivery join message_request request
              on request.id=delivery.request_id and request.tenant_id=delivery.tenant_id
            where delivery.id > #{afterDeliveryId} and request.source_app_id is not null
              and delivery.status in ('PENDING','SENDING','RETRYING')
            order by delivery.id limit #{limit}
            """)
    List<NotificationDeliveryRecoveryReference> findDeliveryRecoveryCandidates(
            @Param("afterDeliveryId") Long afterDeliveryId, @Param("limit") int limit);

    @Select("""
            select exists(select 1 from message_delivery delivery join message_request request
                on request.id=delivery.request_id and request.tenant_id=delivery.tenant_id
                where delivery.tenant_id=#{tenantId} and request.source_app_id=#{sourceAppId}
                    and delivery.id=#{deliveryId} and delivery.channel='EMAIL' and delivery.smtp_data_version is not null)
            """)
    boolean hasSmtpDataFence(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("deliveryId") Long deliveryId);

    @Select("""
            select delivery.wrapped_sms_effect_at from message_delivery delivery join message_request request
                on request.id=delivery.request_id and request.tenant_id=delivery.tenant_id
                where delivery.tenant_id=#{tenantId} and request.source_app_id=#{sourceAppId}
                    and delivery.id=#{deliveryId} and delivery.channel='SMS' and delivery.wrapped_sms_effect_version is not null
            """)
    Instant wrappedSmsEffectAdmittedAt(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("deliveryId") Long deliveryId);

    @Select("""
            select delivery.dingtalk_effect_at from message_delivery delivery join message_request request
                on request.id=delivery.request_id and request.tenant_id=delivery.tenant_id
                where delivery.tenant_id=#{tenantId} and request.source_app_id=#{sourceAppId}
                    and delivery.id=#{deliveryId} and delivery.channel='DINGTALK' and delivery.dingtalk_effect_version is not null
            """)
    Instant dingTalkEffectAdmittedAt(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("deliveryId") Long deliveryId);

    @Update("""
            update message_delivery delivery
            set subject_snapshot=#{next.subjectSnapshot}, body_snapshot=#{next.bodySnapshot},
                channel_payload_snapshot=cast(#{next.channelPayloadSnapshot} as jsonb),
                status=#{next.status}, next_retry_at=#{next.nextRetryAt}, attempts=#{next.attempts},
                provider_code=#{next.providerCode}, channel_account_id=#{next.channelAccountId},
                provider_message_id=#{next.providerMessageId}, provider_status=#{next.providerStatus},
                provider_error_code=#{next.providerErrorCode}, provider_error_message=#{next.providerErrorMessage},
                sent_at=#{next.sentAt}, delivered_at=#{next.deliveredAt}, failed_at=#{next.failedAt},
                updated_at=#{next.updatedAt}, version_no=#{next.versionNo}
            where delivery.id=#{next.id} and delivery.tenant_id=#{next.tenantId}
              and delivery.request_id=#{next.requestId} and delivery.version_no=#{expectedVersion}
              and ((delivery.smtp_data_version is null and delivery.wrapped_sms_effect_version is null
                  and delivery.dingtalk_effect_version is null) or #{next.status} in ('SENT','DELIVERED','UNKNOWN'))
              and not jsonb_exists(delivery.channel_payload_snapshot,'notificationSecret')
              and exists (select 1 from message_request request
                  where request.id=delivery.request_id and request.tenant_id=delivery.tenant_id
                    and request.source_app_id=#{sourceAppId})
            """)
    int compareAndSetDelivery(@Param("sourceAppId") Long sourceAppId, @Param("expectedVersion") Long expectedVersion,
            @Param("next") MessageDeliveryEntity next);

    @Update("""
            update message_delivery delivery
            set subject_snapshot=#{next.subjectSnapshot}, body_snapshot=#{next.bodySnapshot},
                channel_payload_snapshot=cast(#{next.channelPayloadSnapshot} as jsonb),
                status=#{next.status}, next_retry_at=#{next.nextRetryAt}, attempts=#{next.attempts},
                provider_code=#{next.providerCode}, channel_account_id=#{next.channelAccountId},
                provider_message_id=#{next.providerMessageId}, provider_status=#{next.providerStatus},
                provider_error_code=#{next.providerErrorCode}, provider_error_message=#{next.providerErrorMessage},
                sent_at=#{next.sentAt}, delivered_at=#{next.deliveredAt}, failed_at=#{next.failedAt},
                updated_at=#{next.updatedAt}, version_no=#{next.versionNo}
            where delivery.id=#{next.id} and delivery.tenant_id=#{next.tenantId}
              and delivery.request_id=#{next.requestId} and delivery.version_no=#{expectedVersion}
              and ((delivery.smtp_data_version is null and delivery.wrapped_sms_effect_version is null
                  and delivery.dingtalk_effect_version is null) or #{next.status} in ('SENT','DELIVERED','UNKNOWN'))
              and jsonb_typeof(delivery.channel_payload_snapshot->'notificationSecret')='object'
              and exists (select 1 from message_request request
                  where request.id=delivery.request_id and request.tenant_id=delivery.tenant_id
                    and request.source_app_id=#{sourceAppId}
                    and not jsonb_exists(request.variable_snapshot,'notificationSecretErased'))
            """)
    int compareAndSetSecretDelivery(@Param("sourceAppId") Long sourceAppId, @Param("expectedVersion") Long expectedVersion,
            @Param("next") MessageDeliveryEntity next);

    @Update("""
            update message_delivery delivery
            set subject_snapshot=#{next.subjectSnapshot}, body_snapshot=#{next.bodySnapshot},
                channel_payload_snapshot=cast(#{next.channelPayloadSnapshot} as jsonb),
                status=#{next.status}, next_retry_at=#{next.nextRetryAt}, attempts=#{next.attempts},
                provider_code=#{next.providerCode}, channel_account_id=#{next.channelAccountId},
                provider_message_id=#{next.providerMessageId}, provider_status=#{next.providerStatus},
                provider_error_code=#{next.providerErrorCode}, provider_error_message=#{next.providerErrorMessage},
                sent_at=#{next.sentAt}, delivered_at=#{next.deliveredAt}, failed_at=#{next.failedAt},
                updated_at=#{next.updatedAt}, version_no=#{next.versionNo},
                dingtalk_effect_version=null, dingtalk_effect_reference=null, dingtalk_effect_at=null, dingtalk_policy_revision=null
            where delivery.id=#{next.id} and delivery.tenant_id=#{next.tenantId}
              and delivery.request_id=#{next.requestId} and delivery.version_no=#{expectedVersion}
              and delivery.channel='DINGTALK' and delivery.status='SENDING'
              and #{next.status} in ('RETRYING','FAILED')
              and (delivery.dingtalk_effect_version is null or delivery.dingtalk_effect_version=#{expectedVersion})
              and ((#{secret} and jsonb_typeof(delivery.channel_payload_snapshot->'notificationSecret')='object')
                  or (not #{secret} and not jsonb_exists(delivery.channel_payload_snapshot,'notificationSecret')))
              and exists (select 1 from message_request request
                  where request.id=delivery.request_id and request.tenant_id=delivery.tenant_id
                    and request.source_app_id=#{sourceAppId}
                    and (not #{secret} or not jsonb_exists(request.variable_snapshot,'notificationSecretErased')))
            """)
    int compareAndSetDingTalkRetryOutcome(@Param("sourceAppId") Long sourceAppId, @Param("expectedVersion") Long expectedVersion,
            @Param("next") MessageDeliveryEntity next, @Param("secret") boolean secret);

    @Select("""
            select delivery.id, delivery.subject_snapshot, delivery.body_snapshot,
              delivery.channel_payload_snapshot::text as payload, delivery.status
            from message_delivery delivery join message_request request on request.id=delivery.request_id
              and request.tenant_id=delivery.tenant_id
            where request.tenant_id=#{tenantId} and request.source_app_id=#{appId} and request.id=#{requestId}
            order by delivery.id for update of delivery
            """)
    @ConstructorArgs({@Arg(column="id", javaType=Long.class, id=true), @Arg(column="subject_snapshot", javaType=String.class),
            @Arg(column="body_snapshot", javaType=String.class), @Arg(column="payload", javaType=String.class),
            @Arg(column="status", javaType=String.class)})
    List<LegacyNotificationSecretDelivery> lockLegacySecretDeliveries(@Param("tenantId") Long tenantId,
            @Param("appId") Long appId, @Param("requestId") Long requestId);

    @Update("""
            update message_delivery set subject_snapshot=null, body_snapshot='[REDACTED]',
              channel_payload_snapshot=cast(#{snapshot} as jsonb), provider_error_message=null, version_no=version_no+1
            where tenant_id=#{tenantId} and id=#{id}
              and request_id in (select id from message_request where tenant_id=#{tenantId} and source_app_id=#{appId})
            """)
    int sealLegacySecretDelivery(@Param("tenantId") Long tenantId, @Param("appId") Long appId,
            @Param("id") Long id, @Param("snapshot") String snapshot);

    /** Lock after the caller locks the scoped request roots. */
    @Select("""
            <script>
            select delivery.id as delivery_id, delivery.request_id, delivery.version_no, delivery.status
            from message_delivery delivery join message_request request
                on request.id=delivery.request_id and request.tenant_id=delivery.tenant_id
            where delivery.tenant_id=#{tenantId} and request.source_app_id=#{sourceAppId}
                and delivery.channel='SMS'
                and delivery.request_id in <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                <if test="activeOnly">and delivery.status in ('PENDING','SENDING','RETRYING')</if>
            order by delivery.id for update of delivery
            </script>
            """)
    @ConstructorArgs({@Arg(column="delivery_id", javaType=Long.class, id=true),
            @Arg(column="request_id", javaType=Long.class), @Arg(column="version_no", javaType=Long.class),
            @Arg(column="status", javaType=MessageDeliveryStatus.class)})
    List<SmsDeliveryClaim> lockSmsDeliveryClaims(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("ids") List<Long> requestIds, @Param("activeOnly") boolean activeOnly);

    record SmsDeliveryClaim(Long deliveryId, Long requestId, Long versionNo, MessageDeliveryStatus status) { }

    /** Publish the journal outcome and erase its delivery snapshot in one versioned transition. */
    @Update("""
            update message_delivery delivery
            set status=case when #{accepted} then 'SENT' else 'UNKNOWN' end,
                subject_snapshot=null, body_snapshot='[REDACTED]',
                channel_payload_snapshot='{"notificationSecretErased":true}'::jsonb,
                provider_error_message=null, next_retry_at=null, version_no=delivery.version_no+1,
                provider_code=case when #{accepted} then #{providerCode} else delivery.provider_code end,
                provider_message_id=#{providerMessageId}, provider_status=null,
                provider_error_code=case when #{accepted} then null else 'SMS_ACCEPTANCE_UNKNOWN' end,
                sent_at=case when #{accepted} then #{now} else delivery.sent_at end,
                failed_at=case when #{accepted} then null else cast(#{now} as timestamptz) end,
                updated_at=#{now}
            where delivery.id=#{claim.deliveryId} and delivery.request_id=#{claim.requestId} and delivery.tenant_id=#{tenantId}
                and delivery.version_no=#{claim.versionNo} and delivery.channel='SMS'
                and delivery.status in ('PENDING','SENDING','RETRYING')
                and exists (select 1 from message_request request where request.id=delivery.request_id
                    and request.tenant_id=delivery.tenant_id and request.source_app_id=#{sourceAppId})
            """)
    int projectNativeSmsSecretOutcome(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("claim") SmsDeliveryClaim claim, @Param("accepted") boolean accepted,
            @Param("providerCode") String providerCode, @Param("providerMessageId") String providerMessageId,
            @Param("now") Instant now);

    /** Skip completed redaction, including the safe generic message on an already-erased UNKNOWN SMS. */
    @Update("""
            <script>
            update message_delivery set subject_snapshot = null, body_snapshot = '[REDACTED]',
                channel_payload_snapshot = '{"notificationSecretErased":true}'::jsonb,
                provider_error_message = null,
                provider_error_code = case
                    when channel='EMAIL' and smtp_data_version is not null and status in ('PENDING','SENDING','RETRYING')
                        then 'EMAIL_ACCEPTANCE_UNKNOWN'
                    when channel='SMS' and wrapped_sms_effect_version is not null and status in ('PENDING','SENDING','RETRYING')
                        then 'SMS_ACCEPTANCE_UNKNOWN'
                    when channel='DINGTALK' and dingtalk_effect_version is not null and status in ('PENDING','SENDING','RETRYING')
                        then 'DINGTALK_ACCEPTANCE_UNKNOWN'
                    when status in ('PENDING','SENDING','RETRYING') then 'NOTIFICATION_SECRET_EXPIRED'
                    else provider_error_code end,
                status = case when channel='HTTP_CALLBACK' then status
                    when (smtp_data_version is not null or wrapped_sms_effect_version is not null or dingtalk_effect_version is not null)
                        and status in ('PENDING','SENDING','RETRYING') then 'UNKNOWN'
                    when status in ('PENDING','SENDING','RETRYING') then 'FAILED' else status end,
                next_retry_at = null, version_no = version_no + 1
            where tenant_id = #{tenantId}
              and request_id in (select id from message_request where tenant_id = #{tenantId} and source_app_id = #{sourceAppId})
              and request_id in <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
              and (subject_snapshot is not null or body_snapshot is distinct from '[REDACTED]'
                  or channel_payload_snapshot is distinct from '{"notificationSecretErased":true}'::jsonb
                  or next_retry_at is not null
                  or (provider_error_message is not null and
                      (channel != 'SMS' or status != 'UNKNOWN' or provider_error_message != 'secret notification delivery failed'))
                  or (status in ('PENDING','SENDING','RETRYING') and
                      (channel != 'HTTP_CALLBACK' or provider_error_code is distinct from 'NOTIFICATION_SECRET_EXPIRED')))
            </script>
            """)
    int expireSecretDeliveries(@Param("tenantId") Long tenantId, @Param("sourceAppId") Long sourceAppId,
            @Param("ids") List<Long> ids);

    @Delete("""
            <script>
            delete from message_delivery
            where tenant_id = #{tenantId}
              and request_id in (select id from message_request where tenant_id = #{tenantId} and source_app_id = #{sourceAppId})
              and status in ('SENT', 'DELIVERED', 'READ', 'FAILED', 'CANCELLED', 'SUPPRESSED')
              and updated_at &lt;= #{cutoff}
              and request_id in
              <foreach collection="requestIds" item="requestId" open="(" separator="," close=")">
                  #{requestId}
              </foreach>
            </script>
            """)
    int deleteTerminalByRequestIds(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("cutoff") Instant cutoff,
            @Param("requestIds") List<Long> requestIds
    );
}
