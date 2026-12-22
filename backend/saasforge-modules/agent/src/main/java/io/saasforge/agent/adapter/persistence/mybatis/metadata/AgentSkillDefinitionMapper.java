package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.agent.core.skill.AgentSkillCatalogEntry;
import io.saasforge.agent.core.skill.AgentSkillReleaseNumberAllocation;
import io.saasforge.metadata.MetadataScope;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface AgentSkillDefinitionMapper extends BaseMapper<AgentSkillDefinitionEntity> {

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select d.id as definition_id, r.id as release_id, d.skill_code, d.skill_name, r.release_no, r.content_hash,
                   case when d.tenant_id is null then 'APP' else 'TENANT' end as metadata_scope,
                   (d.status = 'ACTIVE' and r.status = 'ACTIVE') as available
            from agent_skill_definition d
            <choose>
              <when test="!releaseIds.isEmpty()">
                join agent_skill_release r on r.definition_id = d.id and r.app_id = d.app_id
                  and r.tenant_id is not distinct from d.tenant_id and r.id in
                  <foreach collection="releaseIds" item="releaseId" open="(" separator="," close=")">#{releaseId}</foreach>
              </when>
              <otherwise>
                join agent_metadata_publication_selection p
                  on p.resource_type = 'AGENT_SKILL_RELEASE' and p.app_id = d.app_id
                  and p.tenant_id is not distinct from d.tenant_id and p.parent_id = d.id
                  and p.resource_code = d.skill_code and not p.author_absent
                join agent_skill_release r on r.id = p.selected_version_id and r.definition_id = d.id
                  and r.app_id = d.app_id and r.tenant_id is not distinct from d.tenant_id and r.status = 'ACTIVE'
              </otherwise>
            </choose>
            where d.app_id = #{appId} and (d.tenant_id is null or d.tenant_id = #{tenantId})
              and not exists (
                  select 1 from agent_metadata_publication_selection w
                  where w.resource_type = 'AGENT_SKILL_RELEASE' and w.app_id = d.app_id
                    and w.tenant_id is not distinct from d.tenant_id and w.parent_id = d.id and w.author_absent
              )
            <if test="releaseIds.isEmpty()">
              and d.id &gt; #{afterIdExclusive} and d.status = 'ACTIVE'
              and (d.tenant_id is not null or not exists (
                  select 1 from agent_skill_definition t
                  where t.app_id = d.app_id and t.tenant_id = #{tenantId} and t.skill_code = d.skill_code
                    and not exists (
                        select 1 from agent_metadata_publication_selection w
                        where w.resource_type = 'AGENT_SKILL_RELEASE' and w.app_id = t.app_id
                          and w.tenant_id = t.tenant_id and w.parent_id = t.id and w.author_absent
                    )
              ))
              <if test="keyword != null">
                and (strpos(lower(d.skill_code), lower(#{keyword})) &gt; 0
                     or strpos(lower(d.skill_name), lower(#{keyword})) &gt; 0)
              </if>
            </if>
            order by d.id, r.id
            limit #{limit}
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "definition_id", javaType = Long.class),
            @Arg(column = "release_id", javaType = Long.class),
            @Arg(column = "skill_code", javaType = String.class),
            @Arg(column = "skill_name", javaType = String.class),
            @Arg(column = "release_no", javaType = int.class),
            @Arg(column = "content_hash", javaType = String.class),
            @Arg(column = "metadata_scope", javaType = MetadataScope.class),
            @Arg(column = "available", javaType = boolean.class)
    })
    List<AgentSkillCatalogEntry> selectCatalog(
            @Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("afterIdExclusive") long afterIdExclusive, @Param("limit") int limit,
            @Param("keyword") String keyword, @Param("releaseIds") List<Long> releaseIds
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select d.id,
                   d.app_id,
                   d.tenant_id,
                   d.skill_code,
                   d.skill_name,
                   d.description,
                   d.status,
                   d.last_release_no,
                   d.created_by_type,
                   d.created_by_id,
                   d.updated_by_type,
                   d.updated_by_id,
                   d.created_at,
                   d.updated_at,
                   d.version_no
            from agent_skill_definition d
            where not exists (select 1 from agent_metadata_publication_selection w
                where w.resource_type = 'AGENT_SKILL_RELEASE' and w.app_id = d.app_id
                  and w.tenant_id is not distinct from d.tenant_id and w.parent_id = d.id
                  and w.author_absent)
              and d.id = #{id}
              and d.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and d.tenant_id is null
              </when>
              <otherwise>
              and (d.tenant_id = #{tenantId} or d.tenant_id is null)
              </otherwise>
            </choose>
            </script>
            """)
    @Results(id = "agentSkillDefinitionMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "app_id", property = "appId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "skill_code", property = "skillCode"),
            @Result(column = "skill_name", property = "skillName"),
            @Result(column = "description", property = "description"),
            @Result(column = "status", property = "status"),
            @Result(column = "last_release_no", property = "lastReleaseNo"),
            @Result(column = "created_by_type", property = "createdByType"),
            @Result(column = "created_by_id", property = "createdById"),
            @Result(column = "updated_by_type", property = "updatedByType"),
            @Result(column = "updated_by_id", property = "updatedById"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo")
    })
    AgentSkillDefinitionEntity selectVisibleById(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("id") Long id
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select d.id,
                   d.app_id,
                   d.tenant_id,
                   d.skill_code,
                   d.skill_name,
                   d.description,
                   d.status,
                   d.last_release_no,
                   d.created_by_type,
                   d.created_by_id,
                   d.updated_by_type,
                   d.updated_by_id,
                   d.created_at,
                   d.updated_at,
                   d.version_no
            from agent_skill_definition d
            where not exists (select 1 from agent_metadata_publication_selection w
                where w.resource_type = 'AGENT_SKILL_RELEASE' and w.app_id = d.app_id
                  and w.tenant_id is not distinct from d.tenant_id and w.parent_id = d.id
                  and w.author_absent)
              and d.app_id = #{appId}
              and d.skill_code = #{code}
            <choose>
              <when test="tenantId == null">
              and d.tenant_id is null
              order by d.id asc
              </when>
              <otherwise>
              and (d.tenant_id = #{tenantId} or d.tenant_id is null)
              order by case when d.tenant_id = #{tenantId} then 0 else 1 end, d.id asc
              </otherwise>
            </choose>
            limit 1
            </script>
            """)
    @ResultMap("agentSkillDefinitionMap")
    AgentSkillDefinitionEntity selectVisibleByCode(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("code") String code
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select d.id,
                   d.app_id,
                   d.tenant_id,
                   d.skill_code,
                   d.skill_name,
                   d.description,
                   d.status,
                   d.last_release_no,
                   d.created_by_type,
                   d.created_by_id,
                   d.updated_by_type,
                   d.updated_by_id,
                   d.created_at,
                   d.updated_at,
                   d.version_no
            from agent_skill_definition d
            where not exists (select 1 from agent_metadata_publication_selection w
                where w.resource_type = 'AGENT_SKILL_RELEASE' and w.app_id = d.app_id
                  and w.tenant_id is not distinct from d.tenant_id and w.parent_id = d.id
                  and w.author_absent)
              and d.app_id = #{appId}
              and d.id &gt; #{afterIdExclusive}
            <choose>
              <when test="tenantId == null">
              and d.tenant_id is null
              </when>
              <otherwise>
              and (
                  d.tenant_id = #{tenantId}
                  or (
                      d.tenant_id is null
                      and not exists (
                          select 1
                          from agent_skill_definition tenant_d
            where not exists (select 1 from agent_metadata_publication_selection w
                where w.resource_type = 'AGENT_SKILL_RELEASE' and w.app_id = tenant_d.app_id
                  and w.tenant_id is not distinct from tenant_d.tenant_id and w.parent_id = tenant_d.id
                  and w.author_absent)
              and tenant_d.app_id = d.app_id
                            and tenant_d.tenant_id = #{tenantId}
                            and tenant_d.skill_code = d.skill_code
                      )
                  )
              )
              </otherwise>
            </choose>
            order by d.id asc
            limit #{limit}
            </script>
            """)
    @ResultMap("agentSkillDefinitionMap")
    List<AgentSkillDefinitionEntity> selectVisiblePage(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("afterIdExclusive") long afterIdExclusive,
            @Param("limit") int limit
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            update agent_skill_definition
            set last_release_no = last_release_no + 1,
                updated_at = #{now},
                version_no = version_no + 1
            where id = #{definitionId}
              and app_id = #{appId}
              and tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
              and version_no = #{expectedVersionNo}
              and last_release_no = #{expectedLastReleaseNo}
            returning last_release_no, version_no
            """)
    @ConstructorArgs({
            @Arg(column = "last_release_no", javaType = int.class),
            @Arg(column = "version_no", javaType = long.class)
    })
    AgentSkillReleaseNumberAllocation advanceReleaseSequence(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("definitionId") Long definitionId,
            @Param("expectedVersionNo") long expectedVersionNo,
            @Param("expectedLastReleaseNo") int expectedLastReleaseNo,
            @Param("now") Instant now
    );

    @Update("""
            update agent_skill_definition
            set skill_code = #{entity.skillCode},
                skill_name = #{entity.skillName},
                description = #{entity.description,jdbcType=VARCHAR},
                status = #{entity.status},
                last_release_no = #{entity.lastReleaseNo},
                updated_by_type = #{entity.updatedByType,jdbcType=VARCHAR},
                updated_by_id = #{entity.updatedById,jdbcType=BIGINT},
                updated_at = #{entity.updatedAt},
                version_no = version_no + 1
            where id = #{entity.id}
              and app_id = #{entity.appId}
              and tenant_id is not distinct from #{entity.tenantId,jdbcType=BIGINT}
              and version_no = #{expectedVersionNo}
            """)
    int updateIfVersionMatches(
            @Param("entity") AgentSkillDefinitionEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );

    @Select("<script>select * from agent_skill_definition ${ew.customSqlSegment}</script>")
    @ResultMap("agentSkillDefinitionMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentSkillDefinitionEntity> selectFresh(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<AgentSkillDefinitionEntity> query);

    @Select("<script>select count(*) from agent_skill_definition ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    long countFresh(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<AgentSkillDefinitionEntity> query);
}
