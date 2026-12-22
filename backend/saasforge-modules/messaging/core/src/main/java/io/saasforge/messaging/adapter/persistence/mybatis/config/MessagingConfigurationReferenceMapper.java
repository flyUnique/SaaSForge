package io.saasforge.messaging.adapter.persistence.mybatis.config;

import io.saasforge.messaging.core.config.MessagingReferenceSummary;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface MessagingConfigurationReferenceMapper {
    @Select("""
            select (select count(*) from messaging_outbox_message m where m.connection_id=c.id and m.status in ('PENDING','RETRY','SENDING')) as pending_outbox,
                   (select count(*) from messaging_async_job_target p where p.connection_id=c.id) as retained_task_targets,
                   (select count(*) from messaging_subscription s join messaging_subscription_revision r on r.id=s.active_revision_id
                    where s.status='ACTIVE' and r.connection_id=c.id) as active_subscriptions,
                   'UNKNOWN' as broker_backlog
            from messaging_connection c where c.id=#{id} and c.scope=#{scope} and c.app_id is not distinct from #{appId,jdbcType=BIGINT}
            """)
    MessagingReferenceSummary connection(@Param("scope") String scope,@Param("appId") Long appId,@Param("id") Long id);
    @Select("""
            select (select count(*) from messaging_outbox_message m where m.binding_revision_id in (select id from messaging_binding_revision where binding_id=c.id) and m.status in ('PENDING','RETRY','SENDING')) as pending_outbox,
                   (select count(*) from messaging_async_job_target p where p.binding_revision_id in (select id from messaging_binding_revision where binding_id=c.id)) as retained_task_targets,
                   (select count(*) from messaging_subscription s join messaging_subscription_revision r on r.id=s.active_revision_id
                    where s.status='ACTIVE' and r.binding_revision_id in (select id from messaging_binding_revision where binding_id=c.id)) as active_subscriptions,
                   'UNKNOWN' as broker_backlog
            from messaging_binding c where c.id=#{id} and c.scope=#{scope} and c.app_id is not distinct from #{appId,jdbcType=BIGINT}
            """)
    MessagingReferenceSummary binding(@Param("scope") String scope,@Param("appId") Long appId,@Param("id") Long id);
    @Select("""
            select coalesce((select action='DRAIN' from messaging_configuration_action
                where scope=#{scope} and app_id is not distinct from #{appId,jdbcType=BIGINT} and resource_kind='SUBSCRIPTION' and resource_id=#{id}
                and action in ('CREATE','ACTIVATE','DISABLE','ARCHIVE','DRAIN') order by occurred_at desc,id desc limit 1),false)
            """)
    boolean draining(@Param("scope") String scope,@Param("appId") Long appId,@Param("id") Long id);
}
