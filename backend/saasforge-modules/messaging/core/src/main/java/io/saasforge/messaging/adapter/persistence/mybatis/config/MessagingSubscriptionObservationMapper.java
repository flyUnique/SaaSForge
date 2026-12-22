package io.saasforge.messaging.adapter.persistence.mybatis.config;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
@Mapper
public interface MessagingSubscriptionObservationMapper extends BaseMapper<MessagingSubscriptionObservationEntity> {
    @Insert("""
            insert into messaging_subscription_observation(id,scope,app_id,subscription_id,subscription_revision_id,execution_scope,tenant_id,source_app_id,node_ref,boot_ref,worker_group,state,error_code,heartbeat_at,observed_at)
            values(#{r.id},#{r.scope},#{r.appId},#{r.subscriptionId},#{r.subscriptionRevisionId},'PLATFORM',#{r.tenantId},null,#{r.nodeRef},#{r.bootRef},#{r.workerGroup},#{r.state},#{r.errorCode},#{r.heartbeatAt},#{r.observedAt})
            on conflict(subscription_id,node_ref,boot_ref) do update set subscription_revision_id=excluded.subscription_revision_id,
                worker_group=excluded.worker_group,state=excluded.state,error_code=excluded.error_code,heartbeat_at=excluded.heartbeat_at,observed_at=excluded.observed_at
            where messaging_subscription_observation.scope=excluded.scope
                and messaging_subscription_observation.app_id is not distinct from excluded.app_id
                and messaging_subscription_observation.tenant_id=excluded.tenant_id
            """)
    int upsert(@Param("r") MessagingSubscriptionObservationEntity row);
}
