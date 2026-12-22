package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface MessagingBindingMapper extends BaseMapper<MessagingBindingEntity> {
    @Select("select pg_advisory_xact_lock(hashtextextended(#{key}, 0))")
    String lockDefaultChannel(@Param("key") String key);
    @Select("""
            select exists(select 1 from messaging_subscription s join messaging_subscription_revision r on s.active_revision_id=r.id
                join messaging_binding_revision b on r.binding_revision_id=b.id where b.binding_id=#{id} and s.status='ACTIVE')
                or exists(select 1 from messaging_outbox_message o join messaging_binding_revision r on r.id=o.binding_revision_id
                    where r.binding_id=#{id} and o.status in ('PENDING','RETRY','SENDING'))
                or exists(select 1 from messaging_async_job_target t join messaging_binding_revision r on r.id=t.binding_revision_id where r.binding_id=#{id})
            """)
    boolean hasActiveReferences(@Param("id") Long id);
}
