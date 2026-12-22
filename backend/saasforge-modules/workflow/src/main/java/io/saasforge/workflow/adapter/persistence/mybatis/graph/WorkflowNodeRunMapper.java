package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface WorkflowNodeRunMapper extends BaseMapper<WorkflowNodeRunEntity> {

    @Select("""
            select min(due_at) from (
                select case when node.status = 'READY' then coalesce(node.ready_at, node.created_at)
                       when node.status = 'RETRY_SCHEDULED' then (node.error_payload ->> 'retryAfter')::timestamptz
                       else node.deadline_at end as due_at
                from workflow_node_run node where node.tenant_id = #{tenantId} and node.workflow_instance_id = #{instanceId}
                  and ((node.status = 'READY' and node.node_type not in ('FORM', 'JOIN'))
                       or node.status = 'RETRY_SCHEDULED'
                       or (node.status in ('WAITING_SIGNAL', 'WAITING_TIMER', 'WAITING_APPROVAL') and exists (
                           select 1 from workflow_node_attempt waiting
                           where waiting.tenant_id = node.tenant_id and waiting.workflow_instance_id = node.workflow_instance_id
                             and waiting.node_run_id = node.id and waiting.status = node.status
                             and not exists (select 1 from workflow_signal_subscription subscription
                                 where subscription.tenant_id = node.tenant_id and subscription.workflow_instance_id = node.workflow_instance_id
                                   and subscription.node_run_id = node.id and subscription.owned)
                             and not exists (select 1 from workflow_node_attempt newer
                                 where newer.tenant_id = waiting.tenant_id and newer.workflow_instance_id = waiting.workflow_instance_id
                                   and newer.node_run_id = waiting.node_run_id and newer.attempt_no > waiting.attempt_no)
                       )))
                union all
                select attempt.lease_until
                from workflow_node_attempt attempt
                join workflow_node_run node on node.id = attempt.node_run_id
                    and node.tenant_id = attempt.tenant_id
                    and node.workflow_instance_id = attempt.workflow_instance_id
                where attempt.tenant_id = #{tenantId} and attempt.workflow_instance_id = #{instanceId}
                  and attempt.status = 'RUNNING' and node.status = 'RUNNING'
                  and not exists (
                      select 1 from workflow_node_attempt newer
                      where newer.tenant_id = attempt.tenant_id
                        and newer.workflow_instance_id = attempt.workflow_instance_id
                        and newer.node_run_id = attempt.node_run_id and newer.attempt_no > attempt.attempt_no
                  )
                union all
                select token.created_at from workflow_token token
                where token.tenant_id = #{tenantId} and token.workflow_instance_id = #{instanceId}
                  and token.status = 'PENDING'
            ) due
            """)
    java.time.Instant selectNextWakeupAt(@Param("tenantId") Long tenantId, @Param("instanceId") Long instanceId);

    @Select("""
            select 'nodes' as kind, status, count(*) as total from workflow_node_run
            where tenant_id = #{tenantId} and workflow_instance_id = #{instanceId} group by status
            union all
            select 'attempts', status, count(*) from workflow_node_attempt
            where tenant_id = #{tenantId} and workflow_instance_id = #{instanceId} group by status
            union all
            select 'tokens', status, count(*) from workflow_token
            where tenant_id = #{tenantId} and workflow_instance_id = #{instanceId} group by status
            union all
            select 'signals', status, count(*) from workflow_signal_subscription
            where tenant_id = #{tenantId} and workflow_instance_id = #{instanceId} group by status
            """)
    List<java.util.Map<String, Object>> selectStatusCounts(@Param("tenantId") Long tenantId,
            @Param("instanceId") Long instanceId);

    @Select("""
            select * from workflow_node_run
            where tenant_id = #{tenantId} and workflow_instance_id = #{instanceId}
            order by (completed_at is not null), created_at desc, id desc
            limit #{limit}
            """)
    List<WorkflowNodeRunEntity> selectSummary(@Param("tenantId") Long tenantId,
            @Param("instanceId") Long instanceId, @Param("limit") int limit);

    @Select("""
            select *
            from workflow_node_run
            where tenant_id = #{tenantId}
              and id = #{nodeRunId}
            for update
            """)
    WorkflowNodeRunEntity selectByTenantAndIdForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("nodeRunId") Long nodeRunId
    );

    @Select("""
            select *
            from workflow_node_run
            where tenant_id = #{tenantId}
              and workflow_instance_id = #{instanceId}
              and status = 'RETRY_SCHEDULED'
              and error_payload ->> 'retryAfter' <= #{dueAt}
            order by error_payload ->> 'retryAfter', id
            limit #{limit}
            """)
    List<WorkflowNodeRunEntity> selectDueRetryNodeRuns(
            @Param("tenantId") Long tenantId,
            @Param("instanceId") Long instanceId,
            @Param("dueAt") String dueAt,
            @Param("limit") int limit
    );
}
