package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface WorkflowApprovalDecisionMapper extends BaseMapper<WorkflowApprovalDecisionEntity> {

    @Select("""
            select *
            from workflow_approval_decision
            where tenant_id = #{tenantId}
              and approval_task_id = #{approvalTaskId}
              and decider_type = #{deciderType}
              and decider_id = #{deciderId}
            """)
    WorkflowApprovalDecisionEntity selectByActor(
            @Param("tenantId") Long tenantId,
            @Param("approvalTaskId") Long approvalTaskId,
            @Param("deciderType") String deciderType,
            @Param("deciderId") String deciderId
    );
}
