package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface WorkflowSignalSubscriptionMapper extends BaseMapper<WorkflowSignalSubscriptionEntity> {

    @Select("""
            select *
            from workflow_signal_subscription
            where tenant_id = #{tenantId}
              and signal_type = #{signalType}
              and correlation_key = #{correlationKey}
              and not owned
            order by id
            limit 1
            """)
    WorkflowSignalSubscriptionEntity selectBySignal(
            @Param("tenantId") Long tenantId,
            @Param("signalType") String signalType,
            @Param("correlationKey") String correlationKey
    );

    @Select("""
            select *
            from workflow_signal_subscription
            where tenant_id = #{tenantId}
              and signal_type = #{signalType}
              and correlation_key = #{correlationKey}
              and not owned
            order by id
            limit 1
            for update
            """)
    WorkflowSignalSubscriptionEntity selectBySignalForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("signalType") String signalType,
            @Param("correlationKey") String correlationKey
    );

    @Select("""
            <script>
            select * from workflow_signal_subscription
            where tenant_id = #{tenantId} and id = #{subscriptionId} and owned
            <if test="lock">for update</if>
            </script>
            """)
    WorkflowSignalSubscriptionEntity selectOwned(@Param("tenantId") Long tenantId,
            @Param("subscriptionId") Long subscriptionId, @Param("lock") boolean lock);

    @Select("""
            select *
            from workflow_signal_subscription
            where tenant_id = #{tenantId}
              and workflow_instance_id = #{instanceId}
              and status = 'CONSUMED'
            order by consumed_at, id
            """)
    List<WorkflowSignalSubscriptionEntity> selectConsumedByInstance(
            @Param("tenantId") Long tenantId,
            @Param("instanceId") Long instanceId
    );
}
