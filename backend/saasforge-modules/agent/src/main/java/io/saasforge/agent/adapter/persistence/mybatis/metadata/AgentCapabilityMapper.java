package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface AgentCapabilityMapper extends BaseMapper<AgentCapabilityEntity> {

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select c.id,
                   c.app_id,
                   c.tenant_id,
                   c.capability_code,
                   c.capability_name,
                   c.capability_kind,
                   c.status,
                   c.created_by,
                   c.updated_by,
                   c.created_at,
                   c.updated_at,
                   c.version_no
            from agent_capability c
            where not exists (select 1 from agent_metadata_publication_selection w
                where w.resource_type = 'AGENT_CAPABILITY' and w.app_id = c.app_id
                  and w.tenant_id is not distinct from c.tenant_id and w.parent_id = c.id
                  and w.author_absent)
              and c.app_id = #{appId}
              and c.capability_code = #{code}
            <choose>
              <when test="tenantId == null">
              and c.tenant_id is null
              order by c.id asc
              </when>
              <otherwise>
              and (c.tenant_id = #{tenantId} or c.tenant_id is null)
              order by case when c.tenant_id = #{tenantId} then 0 else 1 end, c.id asc
              </otherwise>
            </choose>
            limit 1
            </script>
            """)
    @Results(id = "agentCapabilityMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "app_id", property = "appId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "capability_code", property = "capabilityCode"),
            @Result(column = "capability_name", property = "capabilityName"),
            @Result(column = "capability_kind", property = "capabilityKind"),
            @Result(column = "status", property = "status"),
            @Result(column = "created_by", property = "createdBy"),
            @Result(column = "updated_by", property = "updatedBy"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo")
    })
    AgentCapabilityEntity selectVisibleByCode(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("code") String code
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select c.id,
                   c.app_id,
                   c.tenant_id,
                   c.capability_code,
                   c.capability_name,
                   c.capability_kind,
                   c.status,
                   c.created_by,
                   c.updated_by,
                   c.created_at,
                   c.updated_at,
                   c.version_no
            from agent_capability c
            where not exists (select 1 from agent_metadata_publication_selection w
                where w.resource_type = 'AGENT_CAPABILITY' and w.app_id = c.app_id
                  and w.tenant_id is not distinct from c.tenant_id and w.parent_id = c.id
                  and w.author_absent)
              and c.app_id = #{appId}
              and c.id &gt; #{afterIdExclusive}
            <choose>
              <when test="tenantId == null">
              and c.tenant_id is null
              </when>
              <otherwise>
              and (
                  c.tenant_id = #{tenantId}
                  or (
                      c.tenant_id is null
                      and not exists (
                          select 1
                          from agent_capability tenant_c
            where not exists (select 1 from agent_metadata_publication_selection w
                where w.resource_type = 'AGENT_CAPABILITY' and w.app_id = tenant_c.app_id
                  and w.tenant_id is not distinct from tenant_c.tenant_id and w.parent_id = tenant_c.id
                  and w.author_absent)
              and tenant_c.app_id = c.app_id
                            and tenant_c.tenant_id = #{tenantId}
                            and tenant_c.capability_code = c.capability_code
                      )
                  )
              )
              </otherwise>
            </choose>
            order by c.id asc
            limit #{limit}
            </script>
            """)
    @ResultMap("agentCapabilityMap")
    List<AgentCapabilityEntity> selectVisiblePage(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("afterIdExclusive") long afterIdExclusive,
            @Param("limit") int limit
    );

    @Update("""
            update agent_capability
            set capability_code = #{entity.capabilityCode},
                capability_name = #{entity.capabilityName},
                capability_kind = #{entity.capabilityKind},
                status = #{entity.status},
                updated_by = #{entity.updatedBy,jdbcType=BIGINT},
                updated_at = #{entity.updatedAt},
                version_no = version_no + 1
            where id = #{entity.id}
              and app_id = #{entity.appId}
              and tenant_id is not distinct from #{entity.tenantId,jdbcType=BIGINT}
              and version_no = #{expectedVersionNo}
            """)
    int updateIfVersionMatches(
            @Param("entity") AgentCapabilityEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );

    @Select("<script>select * from agent_capability ${ew.customSqlSegment}</script>")
    @ResultMap("agentCapabilityMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentCapabilityEntity> selectFresh(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<AgentCapabilityEntity> query);

    @Select("<script>select count(*) from agent_capability ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    long countFresh(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<AgentCapabilityEntity> query);
}
