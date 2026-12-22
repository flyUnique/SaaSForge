package io.saasforge.messaging.adapter.persistence.mybatis.config;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface MessagingSubscriptionMapper extends BaseMapper<MessagingSubscriptionEntity> {
    @Select("""
            select exists(select 1 from messaging_consume_log where subscription_id=#{id} and status='PROCESSING')
            """)
    boolean hasActiveReferences(@Param("id") Long id);
    @Select("""
            <script>
            select * from messaging_subscription where status='ACTIVE' and worker_group=#{workerGroup}
            <if test="afterId != null">and id &gt; #{afterId}</if>
            order by id limit #{limit}
            </script>
            """)
    java.util.List<MessagingSubscriptionEntity> findAssigned(@Param("workerGroup") String workerGroup,@Param("afterId") Long afterId,@Param("limit") int limit);

}
