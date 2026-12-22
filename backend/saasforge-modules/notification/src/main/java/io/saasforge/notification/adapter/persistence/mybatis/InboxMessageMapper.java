package io.saasforge.notification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface InboxMessageMapper extends BaseMapper<InboxMessageEntity> {

    @Insert("""
            insert into inbox_message(id,tenant_id,delivery_id,recipient_type,recipient_id,title,content,
                content_format,biz_type,biz_id,action_payload,status,read_at,archived_at,created_at,updated_at)
            select #{next.id},#{next.tenantId},#{next.deliveryId},#{next.recipientType},#{next.recipientId},
                #{next.title},#{next.content},#{next.contentFormat},#{next.bizType},#{next.bizId},
                cast(#{next.actionPayload} as jsonb),#{next.status},#{next.readAt},#{next.archivedAt},
                #{next.createdAt},#{next.updatedAt}
            from (select request.id from message_request request
                where request.id=#{requestId} and request.tenant_id=#{next.tenantId}
                  and request.source_app_id=#{sourceAppId} for key share) request
            join message_delivery delivery on delivery.request_id=request.id
                and delivery.tenant_id=#{next.tenantId} and delivery.id=#{next.deliveryId}
                and delivery.status='SENDING' and delivery.version_no=#{expectedVersion}
            on conflict (tenant_id,delivery_id) do nothing
            """)
    int insertIfAbsent(@Param("sourceAppId") Long sourceAppId, @Param("requestId") Long requestId,
            @Param("expectedVersion") Long expectedVersion, @Param("next") InboxMessageEntity next);

    @Update("""
            <script>
            update inbox_message inbox
            set title = '[REDACTED]',
                content = '[REDACTED]',
                action_payload = '{}'::jsonb
            from message_delivery delivery
            where inbox.tenant_id = #{tenantId}
              and delivery.request_id in (select id from message_request where tenant_id = #{tenantId} and source_app_id = #{sourceAppId})
              and delivery.tenant_id = inbox.tenant_id
              and delivery.id = inbox.delivery_id
              and delivery.request_id in
              <foreach collection="requestIds" item="requestId" open="(" separator="," close=")">
                  #{requestId}
              </foreach>
            </script>
            """)
    int redactContentByRequestIds(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("requestIds") List<Long> requestIds
    );

    @Delete("""
            <script>
            delete from inbox_message inbox
            using message_delivery delivery
            where inbox.tenant_id = #{tenantId}
              and delivery.request_id in (select id from message_request where tenant_id = #{tenantId} and source_app_id = #{sourceAppId})
              and delivery.tenant_id = inbox.tenant_id
              and delivery.id = inbox.delivery_id
              and delivery.request_id in
              <foreach collection="requestIds" item="requestId" open="(" separator="," close=")">
                  #{requestId}
              </foreach>
            </script>
            """)
    int deleteByRequestIds(
            @Param("tenantId") Long tenantId,
            @Param("sourceAppId") Long sourceAppId,
            @Param("requestIds") List<Long> requestIds
    );
}
