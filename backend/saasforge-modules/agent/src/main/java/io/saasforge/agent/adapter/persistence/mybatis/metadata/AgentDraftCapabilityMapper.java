package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AgentDraftCapabilityMapper extends BaseMapper<AgentDraftCapabilityEntity> {

    @Select("""
            select id, app_id, tenant_id, draft_id, capability_version_id, sort_no
            from agent_draft_capability
            where app_id = #{appId}
              and tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
              and draft_id = #{draftId}
            order by sort_no asc, id asc
            """)
    List<AgentDraftCapabilityEntity> selectByDraft(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("draftId") Long draftId
    );

    @Delete("""
            delete from agent_draft_capability
            where app_id = #{appId}
              and tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
              and draft_id = #{draftId}
            """)
    int deleteByDraft(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("draftId") Long draftId);
}
