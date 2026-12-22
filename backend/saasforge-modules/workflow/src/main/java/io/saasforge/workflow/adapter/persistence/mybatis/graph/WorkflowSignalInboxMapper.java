package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface WorkflowSignalInboxMapper extends BaseMapper<WorkflowSignalInboxEntity> {

    @Select("""
            select *
            from workflow_signal_inbox
            where tenant_id = #{tenantId}
              and signal_type = #{signalType}
              and correlation_key = #{correlationKey}
              and message_id = #{messageId}
              and owned_subscription_id is not distinct from #{ownedSubscriptionId,jdbcType=BIGINT}
            for update
            """)
    WorkflowSignalInboxEntity selectByMessageKeyForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("signalType") String signalType,
            @Param("correlationKey") String correlationKey,
            @Param("messageId") String messageId,
            @Param("ownedSubscriptionId") Long ownedSubscriptionId
    );
}
