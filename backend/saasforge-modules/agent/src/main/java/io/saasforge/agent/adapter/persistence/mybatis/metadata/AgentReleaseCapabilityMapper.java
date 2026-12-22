package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AgentReleaseCapabilityMapper extends BaseMapper<AgentReleaseCapabilityEntity> {

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select binding.id,
                   binding.app_id,
                   binding.tenant_id,
                   binding.agent_release_id,
                   binding.capability_version_id,
                   binding.sort_no,
                   binding.created_at,
                   binding.updated_at,
                   capability.capability_code,
                   capability_version.capability_version,
                   capability_version.risk_level,
                   capability_version.minimum_approval_mode
            from agent_release_capability binding
            join agent_capability_version capability_version
              on capability_version.id = binding.capability_version_id
             and capability_version.app_id = binding.app_id
            join agent_capability capability
              on capability.id = capability_version.capability_id
             and capability.app_id = capability_version.app_id
            where binding.agent_release_id = #{releaseId}
              and binding.app_id = #{appId}
              and binding.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
            order by binding.sort_no asc, binding.id asc
            """)
    @Results(id = "agentReleaseCapabilityMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "app_id", property = "appId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "agent_release_id", property = "agentReleaseId"),
            @Result(column = "capability_version_id", property = "capabilityVersionId"),
            @Result(column = "sort_no", property = "sortNo"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "capability_code", property = "capabilityCode"),
            @Result(column = "capability_version", property = "capabilityVersion"),
            @Result(column = "risk_level", property = "riskLevel"),
            @Result(column = "minimum_approval_mode", property = "minimumApprovalMode")
    })
    List<AgentReleaseCapabilityEntity> selectByRelease(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("releaseId") Long releaseId
    );
}
