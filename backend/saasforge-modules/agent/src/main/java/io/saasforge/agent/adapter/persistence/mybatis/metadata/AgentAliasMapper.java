package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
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
public interface AgentAliasMapper extends BaseMapper<AgentAliasEntity> {
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select agent_directory_admit(#{appId},#{tenantId},'DEFINITION',a.release_id,true,null,null)
            from agent_alias a
            join agent_release r on r.app_id=a.app_id and r.id=a.release_id and r.definition_id=a.definition_id
                and r.tenant_id is not distinct from a.tenant_id
            where a.app_id=#{appId} and (a.tenant_id is null or a.tenant_id=#{tenantId})
                and a.id=#{aliasId} and a.release_id=#{releaseId} and a.version_no=#{expected}
                and a.status='ACTIVE' and r.status='ACTIVE'
            for share of a,r
            """)
    Boolean lockActiveRoute(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("aliasId") Long aliasId,
                            @Param("releaseId") Long releaseId, @Param("expected") long expected);


    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select a.id,
                   a.app_id,
                   a.tenant_id,
                   a.definition_id,
                   a.alias_code,
                   a.release_id,
                   a.status,
                   a.created_by,
                   a.updated_by,
                   a.created_at,
                   a.updated_at,
                   a.version_no
            from agent_alias a
            where a.id = #{id}
              and a.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and a.tenant_id is null
              </when>
              <otherwise>
              and (a.tenant_id = #{tenantId} or a.tenant_id is null)
              </otherwise>
            </choose>
            </script>
            """)
    @Results(id = "agentAliasMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "app_id", property = "appId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "definition_id", property = "definitionId"),
            @Result(column = "alias_code", property = "aliasCode"),
            @Result(column = "release_id", property = "releaseId"),
            @Result(column = "status", property = "status"),
            @Result(column = "created_by", property = "createdBy"),
            @Result(column = "updated_by", property = "updatedBy"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo")
    })
    AgentAliasEntity selectVisibleById(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("id") Long id
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select a.id,
                   a.app_id,
                   a.tenant_id,
                   a.definition_id,
                   a.alias_code,
                   a.release_id,
                   a.status,
                   a.created_by,
                   a.updated_by,
                   a.created_at,
                   a.updated_at,
                   a.version_no
            from agent_alias a
            where a.definition_id = #{definitionId}
              and a.alias_code = #{code}
              and a.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and a.tenant_id is null
              order by a.id asc
              </when>
              <otherwise>
              and (a.tenant_id = #{tenantId} or a.tenant_id is null)
              order by case when a.tenant_id = #{tenantId} then 0 else 1 end, a.id asc
              </otherwise>
            </choose>
            limit 1
            </script>
            """)
    @ResultMap("agentAliasMap")
    AgentAliasEntity selectVisibleByCode(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("definitionId") Long definitionId,
            @Param("code") String code
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select a.id,
                   a.app_id,
                   a.tenant_id,
                   a.definition_id,
                   a.alias_code,
                   a.release_id,
                   a.status,
                   a.created_by,
                   a.updated_by,
                   a.created_at,
                   a.updated_at,
                   a.version_no
            from agent_alias a
            where a.definition_id = #{definitionId}
              and a.app_id = #{appId}
              and a.id &gt; #{afterIdExclusive}
            <choose>
              <when test="tenantId == null">
              and a.tenant_id is null
              </when>
              <otherwise>
              and (
                  a.tenant_id = #{tenantId}
                  or (
                      a.tenant_id is null
                      and not exists (
                          select 1
                          from agent_alias tenant_a
                          where tenant_a.app_id = a.app_id
                            and tenant_a.tenant_id = #{tenantId}
                            and tenant_a.definition_id = a.definition_id
                            and tenant_a.alias_code = a.alias_code
                      )
                  )
              )
              </otherwise>
            </choose>
            order by a.id asc
            limit #{limit}
            </script>
            """)
    @ResultMap("agentAliasMap")
    List<AgentAliasEntity> selectVisiblePageByDefinition(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("definitionId") Long definitionId,
            @Param("afterIdExclusive") long afterIdExclusive,
            @Param("limit") int limit
    );

    @Update("""
            update agent_alias
            set release_id = #{releaseId}, updated_by = #{updatedBy},
                updated_at = #{now},
                version_no = version_no + 1
            where id = #{aliasId}
              and app_id = #{appId}
              and tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
              and version_no = #{expectedVersionNo}
            """)
    int compareAndSetRelease(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("aliasId") Long aliasId,
            @Param("expectedVersionNo") long expectedVersionNo,
            @Param("releaseId") Long releaseId,
            @Param("updatedBy") Long updatedBy,
            @Param("now") Instant now
    );
}
