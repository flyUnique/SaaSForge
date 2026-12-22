package io.saasforge.notification.adapter.persistence.mybatis;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface NotificationMqRuleReferenceMapper {
    @Select("""
            select exists(select 1 from message_event_rule r join metadata_publication_head h
                on h.resource_type='MESSAGE_EVENT_RULE' and h.resource_key=r.id::text and h.app_id=r.app_id
                and h.tenant_id is not distinct from r.tenant_id
                and h.metadata_scope=case when r.tenant_id is null then 'APP' else 'TENANT' end
                where r.app_id=#{appId} and r.mq_binding_code=#{code} and r.status='ENABLED' and h.published_revision_id is not null)
            """)
    boolean hasPublishedReference(@Param("appId") Long appId, @Param("code") String code);
}
