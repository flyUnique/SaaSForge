package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AgentReleaseSkillMapper extends BaseMapper<AgentReleaseSkillEntity> {

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select id,
                   app_id,
                   tenant_id,
                   agent_release_id,
                   skill_release_id,
                   skill_code,
                   skill_release_no,
                   skill_content_hash,
                   sort_no,
                   created_at,
                   updated_at
            from agent_release_skill
            where agent_release_id = #{releaseId}
              and app_id = #{appId}
              and tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
            order by sort_no asc, id asc
            """)
    @Results(id = "agentReleaseSkillMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "app_id", property = "appId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "agent_release_id", property = "agentReleaseId"),
            @Result(column = "skill_release_id", property = "skillReleaseId"),
            @Result(column = "skill_code", property = "skillCode"),
            @Result(column = "skill_release_no", property = "skillReleaseNo"),
            @Result(column = "skill_content_hash", property = "skillContentHash"),
            @Result(column = "sort_no", property = "sortNo"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt")
    })
    List<AgentReleaseSkillEntity> selectByRelease(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("releaseId") Long releaseId
    );
}
