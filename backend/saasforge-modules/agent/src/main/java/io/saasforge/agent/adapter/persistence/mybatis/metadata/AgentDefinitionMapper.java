package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.agent.core.definition.AgentReleaseNumberAllocation;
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
public interface AgentDefinitionMapper extends BaseMapper<AgentDefinitionEntity> {

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select d.id,
                   d.app_id,
                   d.tenant_id,
                   d.agent_code,
                   d.agent_name,
                   d.description,
                   d.status,
                   d.last_release_no,
                   d.created_by,
                   d.updated_by,
                   d.created_at,
                   d.updated_at,
                   d.version_no
            from agent_definition d
            where not exists (select 1 from agent_metadata_publication_selection w
                where w.resource_type = 'AGENT_RELEASE' and w.app_id = d.app_id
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
    @Results(id = "agentDefinitionMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "app_id", property = "appId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "agent_code", property = "agentCode"),
            @Result(column = "agent_name", property = "agentName"),
            @Result(column = "description", property = "description"),
            @Result(column = "status", property = "status"),
            @Result(column = "last_release_no", property = "lastReleaseNo"),
            @Result(column = "created_by", property = "createdBy"),
            @Result(column = "updated_by", property = "updatedBy"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo")
    })
    AgentDefinitionEntity selectVisibleById(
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
                   d.agent_code,
                   d.agent_name,
                   d.description,
                   d.status,
                   d.last_release_no,
                   d.created_by,
                   d.updated_by,
                   d.created_at,
                   d.updated_at,
                   d.version_no
            from agent_definition d
            where not exists (select 1 from agent_metadata_publication_selection w
                where w.resource_type = 'AGENT_RELEASE' and w.app_id = d.app_id
                  and w.tenant_id is not distinct from d.tenant_id and w.parent_id = d.id
                  and w.author_absent)
              and d.app_id = #{appId}
              and d.agent_code = #{code}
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
    @ResultMap("agentDefinitionMap")
    AgentDefinitionEntity selectVisibleByCode(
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
                   d.agent_code,
                   d.agent_name,
                   d.description,
                   d.status,
                   d.last_release_no,
                   d.created_by,
                   d.updated_by,
                   d.created_at,
                   d.updated_at,
                   d.version_no
            from agent_definition d
            where not exists (select 1 from agent_metadata_publication_selection w
                where w.resource_type = 'AGENT_RELEASE' and w.app_id = d.app_id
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
                          from agent_definition tenant_d
            where not exists (select 1 from agent_metadata_publication_selection w
                where w.resource_type = 'AGENT_RELEASE' and w.app_id = tenant_d.app_id
                  and w.tenant_id is not distinct from tenant_d.tenant_id and w.parent_id = tenant_d.id
                  and w.author_absent)
              and tenant_d.app_id = d.app_id
                            and tenant_d.tenant_id = #{tenantId}
                            and tenant_d.agent_code = d.agent_code
                      )
                  )
              )
              </otherwise>
            </choose>
            order by d.id asc
            limit #{limit}
            </script>
            """)
    @ResultMap("agentDefinitionMap")
    List<AgentDefinitionEntity> selectVisiblePage(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("afterIdExclusive") long afterIdExclusive,
            @Param("limit") int limit
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            update agent_definition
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
    AgentReleaseNumberAllocation advanceReleaseSequence(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("definitionId") Long definitionId,
            @Param("expectedVersionNo") long expectedVersionNo,
            @Param("expectedLastReleaseNo") int expectedLastReleaseNo,
            @Param("now") Instant now
    );

    @Update("""
            update agent_definition
            set agent_code = #{entity.agentCode},
                agent_name = #{entity.agentName},
                description = #{entity.description,jdbcType=VARCHAR},
                status = #{entity.status},
                last_release_no = #{entity.lastReleaseNo},
                updated_by = #{entity.updatedBy,jdbcType=BIGINT},
                updated_at = #{entity.updatedAt},
                version_no = version_no + 1
            where id = #{entity.id}
              and app_id = #{entity.appId}
              and tenant_id is not distinct from #{entity.tenantId,jdbcType=BIGINT}
              and version_no = #{expectedVersionNo}
            """)
    int updateIfVersionMatches(
            @Param("entity") AgentDefinitionEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );

    @Select("<script>select * from agent_definition ${ew.customSqlSegment}</script>")
    @ResultMap("agentDefinitionMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentDefinitionEntity> selectFresh(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<AgentDefinitionEntity> query);

    @Select("<script>select count(*) from agent_definition ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    long countFresh(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<AgentDefinitionEntity> query);
}
