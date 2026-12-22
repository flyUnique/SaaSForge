package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface WorkflowJoinSnapshotMapper extends BaseMapper<WorkflowJoinSnapshotEntity> {

    @Select("""
            select *
            from workflow_join_snapshot
            where tenant_id = #{tenantId}
              and workflow_instance_id = #{instanceId}
              and join_activation_key = #{joinActivationKey}
            for update
            """)
    WorkflowJoinSnapshotEntity selectByActivationForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("instanceId") Long instanceId,
            @Param("joinActivationKey") String joinActivationKey
    );
}
