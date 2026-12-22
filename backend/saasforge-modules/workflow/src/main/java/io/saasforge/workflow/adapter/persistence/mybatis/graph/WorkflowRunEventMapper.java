package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface WorkflowRunEventMapper extends BaseMapper<WorkflowRunEventEntity> {

    @Select("""
            select coalesce(max(sequence), 0)
            from workflow_run_event
            where tenant_id = #{tenantId}
              and workflow_instance_id = #{instanceId}
            """)
    Long selectMaxSequence(
            @Param("tenantId") Long tenantId,
            @Param("instanceId") Long instanceId
    );

    @Select("""
            select *
            from workflow_run_event
            where tenant_id = #{tenantId}
              and workflow_instance_id = #{instanceId}
            order by sequence asc
            """)
    List<WorkflowRunEventEntity> selectByInstance(
            @Param("tenantId") Long tenantId,
            @Param("instanceId") Long instanceId
    );
}
