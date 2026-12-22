package io.saasforge.messaging.asynctask.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.messaging.core.MessageEnvelope;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

@Mapper
public interface AsyncJobMessageTargetMapper extends BaseMapper<AsyncJobMessageTargetEntity> {
    String JOB_IDS = "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>";
    String UNSETTLED = """
            exists(select 1 from messaging_outbox_message o where o.channel_code='async-job'
                and o.execution_scope=p.execution_scope and o.tenant_id=p.tenant_id
                and o.source_app_id is not distinct from p.source_app_id and o.connection_id=p.connection_id
                and o.message_key='async-job:'||p.job_id::text
                and (o.status not in ('SENT','FAILED') or not exists(select 1 from messaging_consume_log c
                    where c.execution_scope=o.execution_scope and c.tenant_id=o.tenant_id
                        and c.source_app_id is not distinct from o.source_app_id and c.connection_id=o.connection_id
                        and c.consumer_code='async-job' and c.message_id=o.message_id and c.status='SUCCEEDED')))
            """;
    @Select("""
            select exists(select 1 from messaging_outbox_message o
                where o.execution_scope=#{frame.executionScope} and o.tenant_id=#{frame.tenantId}
                    and o.source_app_id is not distinct from #{frame.sourceAppId,jdbcType=BIGINT}
                    and o.connection_id=#{frame.target.connectionId} and o.message_id=#{frame.messageId}
                    and o.message_key=#{frame.messageKey} and o.channel_code='async-job' and o.broker_type=#{frame.brokerType}
                    and o.protocol_version=2 and o.status<>'PENDING' and o.trace_id=#{frame.traceId}
                    and o.created_at=#{frame.createdAt} and o.payload=cast(#{frame.payload} as jsonb)
                    and (o.headers_payload - array(select jsonb_array_elements_text(cast(#{mutableHeaders} as jsonb))))
                        =cast(#{headers} as jsonb)
                    and o.binding_revision_id=#{frame.target.bindingRevisionId}
                    and o.connection_revision_id=#{frame.target.connectionRevisionId}
                    and o.binding_scope=#{frame.target.bindingOwner.scope}
                    and o.binding_app_id is not distinct from #{frame.target.bindingOwner.appId,jdbcType=BIGINT})
            """)
    boolean hasDispatchedFrame(@Param("frame") MessageEnvelope envelope, @Param("headers") String headers,
            @Param("mutableHeaders") String mutableHeaders);

    @Select("<script>select p.job_id from messaging_async_job_target p where p.execution_scope=#{scope} and p.tenant_id=#{tenantId} "
            + "and p.source_app_id is not distinct from #{appId,jdbcType=BIGINT} and p.job_id in " + JOB_IDS + " and " + UNSETTLED + "</script>")
    List<Long> unsettledJobs(@Param("scope") String scope,@Param("tenantId") Long tenantId,@Param("appId") Long appId,@Param("ids") List<Long> ids);

    @Delete("<script>delete from messaging_async_job_target where execution_scope=#{scope} and tenant_id=#{tenantId} "
            + "and source_app_id is not distinct from #{appId,jdbcType=BIGINT} and job_id in " + JOB_IDS + "</script>")
    int deleteForJobs(@Param("scope") String scope,@Param("tenantId") Long tenantId,@Param("appId") Long appId,@Param("ids") List<Long> ids);

    // The existing tenant-maintenance guard receives trusted candidate IDs; every relation restores exact persisted App/scope.
    @Select("<script>select p.job_id from messaging_async_job_target p where p.tenant_id=#{tenantId} and p.job_id in " + JOB_IDS + " and " + UNSETTLED + "</script>")
    List<Long> blockedMaintenanceJobs(@Param("tenantId") Long tenantId,@Param("ids") List<Long> ids);

    @Select("""
            <script>select o.outbox_id from messaging_outbox_message o where o.tenant_id=#{tenantId} and o.outbox_id in
            """ + JOB_IDS + """
            and o.channel_code='async-job' and exists(select 1 from messaging_async_job_target p
                where p.execution_scope=o.execution_scope and p.tenant_id=o.tenant_id
                    and p.source_app_id is not distinct from o.source_app_id and p.connection_id=o.connection_id
                    and o.message_key='async-job:'||p.job_id::text)</script>
            """)
    List<Long> retainedOutbox(@Param("tenantId") Long tenantId,@Param("ids") List<Long> ids);

    @Select("""
            <script>select c.consume_log_id from messaging_consume_log c where c.tenant_id=#{tenantId} and c.consume_log_id in
            """ + JOB_IDS + """
            and c.consumer_code='async-job' and exists(select 1 from messaging_outbox_message o
                join messaging_async_job_target p on p.execution_scope=o.execution_scope and p.tenant_id=o.tenant_id
                    and p.source_app_id is not distinct from o.source_app_id and p.connection_id=o.connection_id
                    and o.message_key='async-job:'||p.job_id::text
                where o.execution_scope=c.execution_scope and o.tenant_id=c.tenant_id
                    and o.source_app_id is not distinct from c.source_app_id and o.connection_id=c.connection_id
                    and o.message_id=c.message_id and o.channel_code='async-job')</script>
            """)
    List<Long> retainedConsumption(@Param("tenantId") Long tenantId,@Param("ids") List<Long> ids);
}
