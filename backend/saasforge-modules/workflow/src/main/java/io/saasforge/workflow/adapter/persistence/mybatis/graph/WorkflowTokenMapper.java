package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

@Mapper
public interface WorkflowTokenMapper extends BaseMapper<WorkflowTokenEntity> {

    @Update("""
            update workflow_token set status = #{status}, consumed_at = #{consumedAt}
            where tenant_id = #{tenantId} and workflow_instance_id = #{instanceId}
              and id = #{tokenId} and status = 'PENDING'
            """)
    int finishPending(@Param("tenantId") Long tenantId, @Param("instanceId") Long instanceId,
            @Param("tokenId") Long tokenId, @Param("status") String status, @Param("consumedAt") Instant consumedAt);
}
