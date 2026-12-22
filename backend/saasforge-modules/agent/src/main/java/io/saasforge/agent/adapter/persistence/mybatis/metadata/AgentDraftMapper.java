package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AgentDraftMapper extends BaseMapper<AgentDraftEntity> {

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
            select exists(select 1 from agent_definition where app_id=#{appId}
                and tenant_id is not distinct from #{tenantId,jdbcType=BIGINT} and id=#{definitionId} for share)
            """)
    boolean lockParent(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
                       @Param("definitionId") Long definitionId);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
            select exists(select 1 from agent_release where app_id=#{appId}
                and tenant_id is not distinct from #{tenantId,jdbcType=BIGINT} and definition_id=#{definitionId}
                and id=#{releaseId} and status<>'ABANDONED' for share)
            """)
    boolean lockRetainedRelease(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
                                @Param("definitionId") Long definitionId, @Param("releaseId") Long releaseId);

    String RETAINED_BINDING = """
             where app_id=#{appId} and (tenant_id is null or tenant_id=#{tenantId,jdbcType=BIGINT})
               and status != 'ABANDONED' and id in
               <foreach item="id" collection="ids" open="(" separator="," close=")">#{id}</foreach>
             order by id for share
            </script>
            """;

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("<script>select id from agent_skill_release " + RETAINED_BINDING)
    java.util.List<Long> lockRetainedSkills(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
                                            @Param("ids") java.util.List<Long> ids);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("<script>select id from agent_capability_version " + RETAINED_BINDING)
    java.util.List<Long> lockRetainedCapabilities(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
                                                  @Param("ids") java.util.List<Long> ids);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
            select coalesce(max(result_version_no),0) from agent_draft_deletion
             where app_id=#{appId} and tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
               and definition_id=#{definitionId}
            """)
    long emptyVersion(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
                      @Param("definitionId") Long definitionId);

    String COLUMNS = """
            d.id, d.app_id, d.tenant_id, d.definition_id, d.base_release_id,
            d.content_payload, d.content_digest, d.safe_summary::text as safe_summary,
            d.materialized_release_id, d.materialized_draft_version_no, d.materialized_content_hash,
            d.last_mutation_id, d.last_mutation_request_hash,
            d.created_by, d.updated_by, d.created_at, d.updated_at, d.version_no
            """;

    @Select("""
            select
            """ + COLUMNS + """
            from agent_draft d
            where d.app_id = #{appId}
              and d.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
              and d.definition_id = #{definitionId}
            limit 1
            """)
    @Results(id = "agentDraftMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "app_id", property = "appId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "definition_id", property = "definitionId"),
            @Result(column = "base_release_id", property = "baseReleaseId"),
            @Result(column = "content_payload", property = "contentPayload"),
            @Result(column = "content_digest", property = "contentDigest"),
            @Result(column = "safe_summary", property = "safeSummary", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "materialized_release_id", property = "materializedReleaseId"),
            @Result(column = "materialized_draft_version_no", property = "materializedDraftVersionNo"),
            @Result(column = "materialized_content_hash", property = "materializedContentHash"),
            @Result(column = "last_mutation_id", property = "lastMutationId"),
            @Result(column = "last_mutation_request_hash", property = "lastMutationRequestHash"),
            @Result(column = "created_by", property = "createdBy"),
            @Result(column = "updated_by", property = "updatedBy"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo")
    })
    AgentDraftEntity selectExact(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("definitionId") Long definitionId
    );

    @Select("""
            select d.id, d.definition_id, d.base_release_id, d.safe_summary::text as safe_summary,
                   d.materialized_release_id, d.materialized_draft_version_no, d.materialized_content_hash,
                   d.updated_at, d.version_no
            from agent_draft d
            where d.app_id = #{appId}
              and d.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
              and d.definition_id = #{definitionId}
            limit 1
            """)
    @Results(id = "agentDraftSafeSummaryMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "definition_id", property = "definitionId"),
            @Result(column = "base_release_id", property = "baseReleaseId"),
            @Result(column = "safe_summary", property = "safeSummary", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "materialized_release_id", property = "materializedReleaseId"),
            @Result(column = "materialized_draft_version_no", property = "materializedDraftVersionNo"),
            @Result(column = "materialized_content_hash", property = "materializedContentHash"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo")
    })
    AgentDraftEntity selectSafeSummary(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("definitionId") Long definitionId
    );

    @Select("""
            select
            """ + COLUMNS + """
            from agent_draft d
            where d.app_id = #{appId}
              and d.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
              and d.definition_id = #{definitionId}
            limit 1
            for update
            """)
    @ResultMap("agentDraftMap")
    AgentDraftEntity selectExactForUpdate(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("definitionId") Long definitionId
    );

    @Select("""
            select exists(
                select 1
                from agent_draft d
                where d.app_id = #{appId}
                  and d.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
                  and d.materialized_release_id = #{releaseId}
            )
            """)
    boolean existsByMaterializedReleaseId(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("releaseId") Long releaseId
    );

    @Update("""
            update agent_draft
            set base_release_id = #{entity.baseReleaseId,jdbcType=BIGINT},
                content_payload = #{entity.contentPayload},
                content_digest = #{entity.contentDigest},
                safe_summary = cast(#{entity.safeSummary} as jsonb),
                materialized_release_id = #{entity.materializedReleaseId,jdbcType=BIGINT},
                materialized_draft_version_no = #{entity.materializedDraftVersionNo,jdbcType=BIGINT},
                materialized_content_hash = #{entity.materializedContentHash,jdbcType=VARCHAR},
                last_mutation_id = #{entity.lastMutationId,jdbcType=VARCHAR},
                last_mutation_request_hash = #{entity.lastMutationRequestHash,jdbcType=VARCHAR},
                updated_by = #{entity.updatedBy},
                updated_at = #{entity.updatedAt},
                version_no = #{entity.versionNo}
            where id = #{entity.id}
              and app_id = #{entity.appId}
              and tenant_id is not distinct from #{entity.tenantId,jdbcType=BIGINT}
              and definition_id = #{entity.definitionId}
              and version_no = #{expectedVersionNo}
            """)
    int updateIfVersionMatches(
            @Param("entity") AgentDraftEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
}
