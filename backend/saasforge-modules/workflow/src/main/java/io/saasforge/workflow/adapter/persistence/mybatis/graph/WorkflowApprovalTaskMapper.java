package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

@Mapper
public interface WorkflowApprovalTaskMapper extends BaseMapper<WorkflowApprovalTaskEntity> {

    @Select("""
            select *
            from workflow_approval_task
            where tenant_id = #{tenantId}
              and node_run_id = #{nodeRunId}
            for update
            """)
    WorkflowApprovalTaskEntity selectByNodeRunForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("nodeRunId") Long nodeRunId
    );

    @Select("""
            select *
            from workflow_approval_task
            where tenant_id = #{tenantId}
              and workflow_instance_id = #{instanceId}
              and status = 'ACTIVE'
              and deadline_at <= #{now}
            order by deadline_at, id
            limit #{limit}
            """)
    List<WorkflowApprovalTaskEntity> selectDueApprovalTasks(
            @Param("tenantId") Long tenantId,
            @Param("instanceId") Long instanceId,
            @Param("now") Instant now,
            @Param("limit") int limit
    );
}
