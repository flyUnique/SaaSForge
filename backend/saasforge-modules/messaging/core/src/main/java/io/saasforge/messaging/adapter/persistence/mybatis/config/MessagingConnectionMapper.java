package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface MessagingConnectionMapper extends BaseMapper<MessagingConnectionEntity> {
    @Select("""
            select exists(select 1 from messaging_binding b join messaging_binding_revision r on b.active_revision_id=r.id where r.connection_id=#{id} and b.status='ACTIVE')
                or exists(select 1 from messaging_subscription s join messaging_subscription_revision r on s.active_revision_id=r.id where r.connection_id=#{id} and s.status='ACTIVE')
                or exists(select 1 from messaging_outbox_message where connection_id=#{id} and status in ('PENDING','RETRY','SENDING'))
                or exists(select 1 from messaging_async_job_target where connection_id=#{id})
            """)
    boolean hasActiveReferences(@Param("id") Long id);
}
