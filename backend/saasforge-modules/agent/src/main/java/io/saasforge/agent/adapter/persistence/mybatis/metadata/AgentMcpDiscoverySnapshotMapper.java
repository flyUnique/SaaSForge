package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AgentMcpDiscoverySnapshotMapper extends BaseMapper<AgentMcpDiscoverySnapshotEntity> {

    @Select("""
            select * from agent_mcp_capability_snapshot where app_id = #{appId} and tenant_id = #{tenantId}
            and connection_id = #{connectionId} and connection_version_no is not null
            order by snapshot_no desc limit 1
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_AgentMcpDiscoverySnapshotEntity")
    AgentMcpDiscoverySnapshotEntity selectLatest(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
                                                 @Param("connectionId") Long connectionId);

    @Select("""
            select * from agent_mcp_capability_snapshot where app_id = #{appId} and tenant_id = #{tenantId}
            and connection_id = #{connectionId} and id = #{snapshotId}
            """)
    @org.apache.ibatis.annotations.ResultMap("mybatis-plus_AgentMcpDiscoverySnapshotEntity")
    AgentMcpDiscoverySnapshotEntity selectExact(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("connectionId") Long connectionId, @Param("snapshotId") Long snapshotId);

    @Select("""
            select coalesce(max(snapshot_no), 0) + 1
            from agent_mcp_capability_snapshot
            where app_id = #{appId}
              and tenant_id = #{tenantId}
              and connection_id = #{connectionId}
            """)
    int selectNextSnapshotNo(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("connectionId") Long connectionId
    );
}
