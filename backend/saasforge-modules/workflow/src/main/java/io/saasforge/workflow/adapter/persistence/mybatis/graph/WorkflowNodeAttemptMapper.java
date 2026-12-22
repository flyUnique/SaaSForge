package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface WorkflowNodeAttemptMapper extends BaseMapper<WorkflowNodeAttemptEntity> {

    @Select("""
            select *
            from workflow_node_attempt
            where tenant_id = #{tenantId}
              and id = #{attemptId}
            for update
            """)
    WorkflowNodeAttemptEntity selectByTenantAndIdForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("attemptId") Long attemptId
    );

    @Select("""
            select coalesce(max(attempt_no), 0) + 1
            from workflow_node_attempt
            where tenant_id = #{tenantId}
              and node_run_id = #{nodeRunId}
            """)
    int selectNextAttemptNo(
            @Param("tenantId") Long tenantId,
            @Param("nodeRunId") Long nodeRunId
    );
}
