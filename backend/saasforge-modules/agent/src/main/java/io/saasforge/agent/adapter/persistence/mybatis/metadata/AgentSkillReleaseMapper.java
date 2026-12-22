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

import java.util.List;

@Mapper
public interface AgentSkillReleaseMapper extends BaseMapper<AgentSkillReleaseEntity> {
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select agent_directory_admit(#{appId},#{tenantId,jdbcType=BIGINT},'SKILL',#{id},true,null,null)")
    boolean lockPublicationGraph(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("id") Long id);


    // Lock the exact version first. Staged cleanup and native withdrawal both
    // lock this row, whereas directory admission alone locks only its parent.
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select coalesce((
                select agent_directory_admit(#{appId},#{tenantId,jdbcType=BIGINT},'DEFINITION',
                                             r.id,#{lockRows},null,null)
                from (
                    select id from agent_release
                     where app_id=#{appId} and (tenant_id is null or tenant_id=#{tenantId,jdbcType=BIGINT})
                       and id=#{releaseId} and status in ('STAGED','ACTIVE')
                    <if test="lockRows">for share</if>
                ) r
            ), false)
            </script>
            """)
    boolean directoryAdmitted(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("releaseId") Long releaseId, @Param("lockRows") boolean lockRows);

    // Shared targets admit same-App consumers from every tenant, private targets only their owner.
    String AGENT_CONSUMERS = """
            from agent_release_skill b
            join agent_release r on r.id = b.agent_release_id and r.app_id = b.app_id
                and r.tenant_id is not distinct from b.tenant_id
            join agent_skill_release target on target.id = b.skill_release_id and target.app_id = b.app_id
                and target.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
                and (target.tenant_id is null or target.tenant_id = r.tenant_id)
            where b.app_id = #{appId} and b.skill_release_id = #{versionId}
            """;
    String SKILL_CONSUMERS = """
            from agent_skill_release_skill b
            join agent_skill_release r on r.id = b.skill_release_id and r.app_id = b.app_id
                and r.tenant_id is not distinct from b.tenant_id
            join agent_skill_release target on target.id = b.dependency_release_id and target.app_id = b.app_id
                and target.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
                and (target.tenant_id is null or target.tenant_id = r.tenant_id)
            where b.app_id = #{appId} and b.dependency_release_id = #{versionId}
            """;

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select(AgentSkillImpactMapper.GRAPH + "select exists(select 1 from impacts where blocking)")
    boolean hasBlockingReferences(@Param("target") io.saasforge.agent.port.metadata.AgentSkillImpactRepository.Target target);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("select exists(select 1 " + AGENT_CONSUMERS + """
            and (exists(select 1 from agent_run run where run.agent_release_id = r.id and run.source_app_id = r.app_id
                      and (r.tenant_id is null or run.tenant_id = r.tenant_id)
                      and run.status in ('QUEUED', 'RUNNING', 'WAITING_APPROVAL', 'CANCEL_REQUESTED'))
                or (r.status <> 'ACTIVE' and exists(select 1 from agent_alias a where a.app_id = r.app_id
                      and a.tenant_id is not distinct from r.tenant_id and a.definition_id = r.definition_id
                      and a.release_id = r.id and a.status = 'ACTIVE'))))
            or exists(select 1 from agent_metadata_installation_publication p
                join agent_metadata_publication_selection s on s.resource_type = p.resource_type
                    and s.app_id = p.app_id and s.tenant_id is not distinct from p.tenant_id
                    and s.resource_code = p.resource_code and s.parent_id = p.parent_id
                    and s.selected_version_id = p.native_version_id
                where p.resource_type = 'AGENT_SKILL_RELEASE' and p.disposition = 'CURRENT'
                    and p.app_id = #{appId} and p.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
                    and p.previous_selected_version_id = #{versionId})
            """)
    boolean hasOtherBlockingReferences(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("versionId") Long versionId);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select v.id from agent_capability_version v
            join agent_capability c on c.id = v.capability_id and c.app_id = v.app_id
                and c.tenant_id is not distinct from v.tenant_id
            where v.app_id = #{appId} and (v.tenant_id is null or v.tenant_id = #{tenantId,jdbcType=BIGINT})
                and v.status = 'ACTIVE' and c.status = 'ACTIVE' and v.id in
                <foreach collection="versionIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            and agent_directory_admit(#{appId},#{tenantId,jdbcType=BIGINT},'CAPABILITY',v.id,true,null,null)
            order by v.id for share of v, c
            </script>
            """)
    List<Long> lockActiveCapabilities(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("versionIds") List<Long> versionIds);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select r.id from agent_skill_release r
            join agent_skill_definition d on d.id = r.definition_id and d.app_id = r.app_id
                and d.tenant_id is not distinct from r.tenant_id
            where r.app_id = #{appId} and (r.tenant_id is null or r.tenant_id = #{tenantId,jdbcType=BIGINT})
                and r.status = 'ACTIVE' and d.status = 'ACTIVE' and r.id in
                <foreach collection="versionIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            order by r.id
            <if test="lockRows">for share of r, d</if>
            </script>
            """)
    List<Long> activeDependencies(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("versionIds") List<Long> versionIds, @Param("lockRows") boolean lockRows);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
            with recursive frozen(id) as (
                select b.skill_release_id from agent_release_skill b
                join agent_release r on r.id = b.agent_release_id and r.app_id = b.app_id
                    and r.tenant_id is not distinct from b.tenant_id
                where b.app_id = #{appId} and (b.tenant_id is null or b.tenant_id = #{tenantId})
                    and b.agent_release_id = #{agentReleaseId}
                union
                select binding.dependency_release_id from frozen f
                join agent_skill_release r on r.id = f.id and r.app_id = #{appId}
                    and (r.tenant_id is null or r.tenant_id = #{tenantId})
                join agent_skill_release_skill binding on binding.skill_release_id = r.id
                    and binding.app_id = r.app_id and binding.tenant_id is not distinct from r.tenant_id
            )
            select id from frozen order by id
            """)
    List<Long> runDependencies(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("agentReleaseId") Long agentReleaseId);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
            select 'AGENT_RELEASE' as resource_type, c.app_id, c.tenant_id, d.agent_code as resource_code, c.id as version_id
            from (select r.*
            """ + AGENT_CONSUMERS + """
            and r.status = 'ACTIVE') c
            join agent_definition d on d.id = c.definition_id and d.app_id = c.app_id
                and d.tenant_id is not distinct from c.tenant_id
            union all
            select 'AGENT_SKILL_RELEASE', c.app_id, c.tenant_id, d.skill_code, c.id
            from (select r.*
            """ + SKILL_CONSUMERS + """
            and r.status = 'ACTIVE') c
            join agent_skill_definition d on d.id = c.definition_id and d.app_id = c.app_id
                and d.tenant_id is not distinct from c.tenant_id
            order by resource_type, app_id, tenant_id, resource_code, version_id limit 1001
            """)
    @org.apache.ibatis.annotations.ConstructorArgs({
            @org.apache.ibatis.annotations.Arg(column = "resource_type", javaType = String.class),
            @org.apache.ibatis.annotations.Arg(column = "app_id", javaType = Long.class),
            @org.apache.ibatis.annotations.Arg(column = "tenant_id", javaType = Long.class),
            @org.apache.ibatis.annotations.Arg(column = "resource_code", javaType = String.class),
            @org.apache.ibatis.annotations.Arg(column = "version_id", javaType = Long.class)
    })
    List<io.saasforge.agent.port.metadata.AgentActiveVersionReference> activeVersionReferences(
            @Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("versionId") Long versionId);

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select count(*) as retained_count, coalesce(max(r.release_no), 0) as max_ordinal,
                   (select s.selected_version_id from agent_metadata_publication_selection s where s.resource_type='AGENT_SKILL_RELEASE' and s.app_id=#{appId} and s.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT} and s.parent_id=#{parentId}) as selected_id,
                   encode(sha256(convert_to(coalesce(string_agg(encode(sha256(convert_to((to_jsonb(r) || jsonb_build_object(
                       'capability_bindings', (select coalesce(jsonb_agg(to_jsonb(c) order by c.sort_no, c.id), '[]'::jsonb)
                           from agent_skill_release_capability c where c.skill_release_id = r.id),
                       'skill_bindings', (select coalesce(jsonb_agg(to_jsonb(s) order by s.sort_no, s.id), '[]'::jsonb)
                           from agent_skill_release_skill s where s.skill_release_id = r.id)
                   ))::text, 'UTF8')), 'hex'), '' order by r.release_no, r.id), '') || coalesce((select to_jsonb(s)::text from agent_metadata_publication_selection s where s.resource_type='AGENT_SKILL_RELEASE' and s.app_id=#{appId} and s.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT} and s.parent_id=#{parentId}), ''), 'UTF8')), 'hex') as state_digest
            from agent_skill_release r
            where r.app_id = #{appId} and r.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
              and r.definition_id = #{parentId}
            """)
    @org.apache.ibatis.annotations.ConstructorArgs({
            @org.apache.ibatis.annotations.Arg(column = "retained_count", javaType = long.class),
            @org.apache.ibatis.annotations.Arg(column = "max_ordinal", javaType = int.class),
            @org.apache.ibatis.annotations.Arg(column = "selected_id", javaType = Long.class),
            @org.apache.ibatis.annotations.Arg(column = "state_digest", javaType = String.class)
    })
    io.saasforge.metadata.installation.NativePublicationHistory selectPublicationHistory(
            @Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("parentId") Long parentId);

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select id from agent_skill_release where app_id = #{appId}
              and tenant_id is not distinct from #{tenantId,jdbcType=BIGINT} and definition_id = #{parentId}
            order by id for update
            """)
    List<Long> lockExactHistory(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("parentId") Long parentId);

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select r.id,
                   r.app_id,
                   r.tenant_id,
                   r.definition_id,
                   r.release_no,
                   r.idempotency_key,
                   r.request_hash,
                   r.status,
                   r.content_payload::text as content_payload,
                   r.content_hash,
                   r.validated_at,
                   r.created_by_type,
                   r.created_by_id,
                   r.published_by_type,
                   r.published_by_id,
                   r.published_at,
                   r.retired_by_type,
                   r.retired_by_id,
                   r.retired_at,
                   r.created_at,
                   r.updated_at,
                   r.version_no
            from agent_skill_release r
            where r.id = #{id}
              and r.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and r.tenant_id is null
              </when>
              <otherwise>
              and (r.tenant_id = #{tenantId} or r.tenant_id is null)
              </otherwise>
            </choose>
            </script>
            """)
    @Results(id = "agentSkillReleaseMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "app_id", property = "appId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "definition_id", property = "definitionId"),
            @Result(column = "release_no", property = "releaseNo"),
            @Result(column = "idempotency_key", property = "idempotencyKey"),
            @Result(column = "request_hash", property = "requestHash"),
            @Result(column = "status", property = "status"),
            @Result(column = "content_payload", property = "contentPayload", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "content_hash", property = "contentHash"),
            @Result(column = "dependency_digest", property = "dependencyDigest"),
            @Result(column = "validated_at", property = "validatedAt"),
            @Result(column = "created_by_type", property = "createdByType"),
            @Result(column = "created_by_id", property = "createdById"),
            @Result(column = "published_by_type", property = "publishedByType"),
            @Result(column = "published_by_id", property = "publishedById"),
            @Result(column = "published_at", property = "publishedAt"),
            @Result(column = "retired_by_type", property = "retiredByType"),
            @Result(column = "retired_by_id", property = "retiredById"),
            @Result(column = "retired_at", property = "retiredAt"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo")
    })
    AgentSkillReleaseEntity selectVisibleById(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("id") Long id
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select r.id,
                   r.app_id,
                   r.tenant_id,
                   r.definition_id,
                   r.release_no,
                   r.idempotency_key,
                   r.request_hash,
                   r.status,
                   r.content_payload::text as content_payload,
                   r.content_hash,
                   r.validated_at,
                   r.created_by_type,
                   r.created_by_id,
                   r.published_by_type,
                   r.published_by_id,
                   r.published_at,
                   r.retired_by_type,
                   r.retired_by_id,
                   r.retired_at,
                   r.created_at,
                   r.updated_at,
                   r.version_no
            from agent_skill_release r
            where r.definition_id = #{definitionId}
              and r.release_no = #{releaseNo}
              and r.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and r.tenant_id is null
              </when>
              <otherwise>
              and (r.tenant_id = #{tenantId} or r.tenant_id is null)
              </otherwise>
            </choose>
            order by r.id asc
            limit 1
            </script>
            """)
    @ResultMap("agentSkillReleaseMap")
    AgentSkillReleaseEntity selectVisibleByDefinitionAndReleaseNo(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("definitionId") Long definitionId,
            @Param("releaseNo") int releaseNo
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select r.id,
                   r.app_id,
                   r.tenant_id,
                   r.definition_id,
                   r.release_no,
                   r.idempotency_key,
                   r.request_hash,
                   r.status,
                   r.content_payload::text as content_payload,
                   r.content_hash,
                   r.validated_at,
                   r.created_by_type,
                   r.created_by_id,
                   r.published_by_type,
                   r.published_by_id,
                   r.published_at,
                   r.retired_by_type,
                   r.retired_by_id,
                   r.retired_at,
                   r.created_at,
                   r.updated_at,
                   r.version_no
            from agent_skill_release r
            where r.definition_id = #{definitionId}
              and r.idempotency_key = #{idempotencyKey}
              and r.app_id = #{appId}
              and r.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
            order by r.id asc
            limit 1
            </script>
            """)
    @ResultMap("agentSkillReleaseMap")
    AgentSkillReleaseEntity selectExactByDefinitionAndIdempotencyKey(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("definitionId") Long definitionId,
            @Param("idempotencyKey") String idempotencyKey
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select r.id,
                   r.app_id,
                   r.tenant_id,
                   r.definition_id,
                   r.release_no,
                   r.idempotency_key,
                   r.request_hash,
                   r.status,
                   r.content_payload::text as content_payload,
                   r.content_hash,
                   r.validated_at,
                   r.created_by_type,
                   r.created_by_id,
                   r.published_by_type,
                   r.published_by_id,
                   r.published_at,
                   r.retired_by_type,
                   r.retired_by_id,
                   r.retired_at,
                   r.created_at,
                   r.updated_at,
                   r.version_no
            from agent_skill_release r
            where r.definition_id = #{definitionId}
              and r.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and r.tenant_id is null
              </when>
              <otherwise>
              and (r.tenant_id = #{tenantId} or r.tenant_id is null)
              </otherwise>
            </choose>
            <if test="beforeReleaseNoExclusive != null">
              and r.release_no &lt; #{beforeReleaseNoExclusive}
            </if>
            order by r.release_no desc, r.id desc
            limit #{limit}
            </script>
            """)
    @ResultMap("agentSkillReleaseMap")
    List<AgentSkillReleaseEntity> selectVisiblePageByDefinition(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("definitionId") Long definitionId,
            @Param("beforeReleaseNoExclusive") Integer beforeReleaseNoExclusive,
            @Param("limit") int limit
    );

    @Update("""
            update agent_skill_release
            set status = #{entity.status},
                published_by_type = #{entity.publishedByType,jdbcType=VARCHAR},
                published_by_id = #{entity.publishedById,jdbcType=BIGINT},
                published_at = #{entity.publishedAt,jdbcType=TIMESTAMP},
                retired_by_type = #{entity.retiredByType,jdbcType=VARCHAR},
                retired_by_id = #{entity.retiredById,jdbcType=BIGINT},
                retired_at = #{entity.retiredAt,jdbcType=TIMESTAMP},
                updated_at = #{entity.updatedAt},
                version_no = version_no + 1
            where id = #{entity.id}
              and app_id = #{entity.appId}
              and tenant_id is not distinct from #{entity.tenantId,jdbcType=BIGINT}
              and version_no = #{expectedVersionNo}
            """)
    int updateStatusIfVersionMatches(
            @Param("entity") AgentSkillReleaseEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
    @Select("""
            <script>
            select r.id,
                   r.app_id,
                   r.tenant_id,
                   r.definition_id,
                   r.release_no,
                   r.idempotency_key,
                   r.request_hash,
                   r.status,
                   r.content_hash,
                   r.validated_at,
                   r.created_by_type,
                   r.created_by_id,
                   r.published_by_type,
                   r.published_by_id,
                   r.published_at,
                   r.retired_by_type,
                   r.retired_by_id,
                   r.retired_at,
                   r.created_at,
                   r.updated_at,
                   r.version_no,
                   encode(sha256(convert_to((select coalesce(jsonb_agg(jsonb_build_object('capabilityVersionId',b.capability_version_id,'capabilityRef',jsonb_build_object('capabilityCode',b.capability_code,'capabilityVersion',b.capability_version)) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_skill_release_capability b where b.skill_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id) || ':' || (select coalesce(jsonb_agg(jsonb_build_object('skillReleaseId',b.dependency_release_id,'skillRef',jsonb_build_object('skillCode',b.dependency_skill_code,'releaseNo',b.dependency_release_no)) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_skill_release_skill b where b.skill_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id), 'UTF8')), 'hex') as dependency_digest
            from agent_skill_release r
            where r.id = #{id}
              and r.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and r.tenant_id is null
              </when>
              <otherwise>
              and (r.tenant_id = #{tenantId} or r.tenant_id is null)
              </otherwise>
            </choose>
            </script>
            """)
    @ResultMap("agentSkillReleaseMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    AgentSkillReleaseEntity selectVisibleByIdDescriptor(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("id") Long id
    );

    @Select("""
            <script>
            select r.id,
                   r.app_id,
                   r.tenant_id,
                   r.definition_id,
                   r.release_no,
                   r.idempotency_key,
                   r.request_hash,
                   r.status,
                   r.content_hash,
                   r.validated_at,
                   r.created_by_type,
                   r.created_by_id,
                   r.published_by_type,
                   r.published_by_id,
                   r.published_at,
                   r.retired_by_type,
                   r.retired_by_id,
                   r.retired_at,
                   r.created_at,
                   r.updated_at,
                   r.version_no,
                   encode(sha256(convert_to((select coalesce(jsonb_agg(jsonb_build_object('capabilityVersionId',b.capability_version_id,'capabilityRef',jsonb_build_object('capabilityCode',b.capability_code,'capabilityVersion',b.capability_version)) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_skill_release_capability b where b.skill_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id) || ':' || (select coalesce(jsonb_agg(jsonb_build_object('skillReleaseId',b.dependency_release_id,'skillRef',jsonb_build_object('skillCode',b.dependency_skill_code,'releaseNo',b.dependency_release_no)) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_skill_release_skill b where b.skill_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id), 'UTF8')), 'hex') as dependency_digest
            from agent_skill_release r
            where r.definition_id = #{definitionId}
              and r.release_no = #{releaseNo}
              and r.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and r.tenant_id is null
              </when>
              <otherwise>
              and (r.tenant_id = #{tenantId} or r.tenant_id is null)
              </otherwise>
            </choose>
            order by r.id asc
            limit 1
            </script>
            """)
    @ResultMap("agentSkillReleaseMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    AgentSkillReleaseEntity selectVisibleByDefinitionAndReleaseNoDescriptor(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("definitionId") Long definitionId,
            @Param("releaseNo") int releaseNo
    );

    @Select("""
            <script>
            select r.id,
                   r.app_id,
                   r.tenant_id,
                   r.definition_id,
                   r.release_no,
                   r.idempotency_key,
                   r.request_hash,
                   r.status,
                   r.content_hash,
                   r.validated_at,
                   r.created_by_type,
                   r.created_by_id,
                   r.published_by_type,
                   r.published_by_id,
                   r.published_at,
                   r.retired_by_type,
                   r.retired_by_id,
                   r.retired_at,
                   r.created_at,
                   r.updated_at,
                   r.version_no,
                   encode(sha256(convert_to((select coalesce(jsonb_agg(jsonb_build_object('capabilityVersionId',b.capability_version_id,'capabilityRef',jsonb_build_object('capabilityCode',b.capability_code,'capabilityVersion',b.capability_version)) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_skill_release_capability b where b.skill_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id) || ':' || (select coalesce(jsonb_agg(jsonb_build_object('skillReleaseId',b.dependency_release_id,'skillRef',jsonb_build_object('skillCode',b.dependency_skill_code,'releaseNo',b.dependency_release_no)) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_skill_release_skill b where b.skill_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id), 'UTF8')), 'hex') as dependency_digest
            from agent_skill_release r
            where r.definition_id = #{definitionId}
              and r.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and r.tenant_id is null
              </when>
              <otherwise>
              and (r.tenant_id = #{tenantId} or r.tenant_id is null)
              </otherwise>
            </choose>
            <if test="beforeReleaseNoExclusive != null">
              and r.release_no &lt; #{beforeReleaseNoExclusive}
            </if>
            order by r.release_no desc, r.id desc
            limit #{limit}
            </script>
            """)
    @ResultMap("agentSkillReleaseMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentSkillReleaseEntity> selectVisiblePageByDefinitionDescriptor(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("definitionId") Long definitionId,
            @Param("beforeReleaseNoExclusive") Integer beforeReleaseNoExclusive,
            @Param("limit") int limit
    );

    @Select("""
            <script>select r.id, r.app_id, r.tenant_id, r.definition_id, r.release_no, r.idempotency_key, r.request_hash, r.status, r.content_payload::text as content_payload, r.content_hash, r.validated_at, r.created_by_type, r.created_by_id, r.published_by_type, r.published_by_id, r.published_at, r.retired_by_type, r.retired_by_id, r.retired_at, r.created_at, r.updated_at, r.version_no, (select coalesce(jsonb_agg(jsonb_build_object('capabilityVersionId',b.capability_version_id,'capabilityRef',jsonb_build_object('capabilityCode',b.capability_code,'capabilityVersion',b.capability_version)) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_skill_release_capability b where b.skill_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id) as capability_bindings_json, (select coalesce(jsonb_agg(jsonb_build_object('skillReleaseId',b.dependency_release_id,'skillRef',jsonb_build_object('skillCode',b.dependency_skill_code,'releaseNo',b.dependency_release_no)) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_skill_release_skill b where b.skill_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id) as skill_bindings_json, encode(sha256(convert_to((select coalesce(jsonb_agg(jsonb_build_object('capabilityVersionId',b.capability_version_id,'capabilityRef',jsonb_build_object('capabilityCode',b.capability_code,'capabilityVersion',b.capability_version)) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_skill_release_capability b where b.skill_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id) || ':' || (select coalesce(jsonb_agg(jsonb_build_object('skillReleaseId',b.dependency_release_id,'skillRef',jsonb_build_object('skillCode',b.dependency_skill_code,'releaseNo',b.dependency_release_no)) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_skill_release_skill b where b.skill_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id), 'UTF8')), 'hex') as dependency_digest from agent_skill_release r  where
            <foreach collection="refs" item="ref" separator=" or ">
            (r.id=#{ref.versionId} and r.app_id=#{ref.identity.appId} and r.tenant_id is not distinct from #{ref.identity.tenantId,jdbcType=BIGINT}
             and r.definition_id=#{ref.identity.resourceKey}::bigint and r.version_no=#{ref.contentRevision}::bigint and r.content_hash=#{ref.contentDigest} and encode(sha256(convert_to((select coalesce(jsonb_agg(jsonb_build_object('capabilityVersionId',b.capability_version_id,'capabilityRef',jsonb_build_object('capabilityCode',b.capability_code,'capabilityVersion',b.capability_version)) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_skill_release_capability b where b.skill_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id) || ':' || (select coalesce(jsonb_agg(jsonb_build_object('skillReleaseId',b.dependency_release_id,'skillRef',jsonb_build_object('skillCode',b.dependency_skill_code,'releaseNo',b.dependency_release_no)) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_skill_release_skill b where b.skill_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id), 'UTF8')), 'hex')=#{ref.dependencyDigest})
            </foreach></script>
            """)
    @Results(id = "agentSkillReleaseMapNative", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "app_id", property = "appId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "definition_id", property = "definitionId"),
            @Result(column = "release_no", property = "releaseNo"),
            @Result(column = "idempotency_key", property = "idempotencyKey"),
            @Result(column = "request_hash", property = "requestHash"),
            @Result(column = "status", property = "status"),
            @Result(column = "content_payload", property = "contentPayload", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "content_hash", property = "contentHash"),
            @Result(column = "dependency_digest", property = "dependencyDigest"),
            @Result(column = "validated_at", property = "validatedAt"),
            @Result(column = "created_by_type", property = "createdByType"),
            @Result(column = "created_by_id", property = "createdById"),
            @Result(column = "published_by_type", property = "publishedByType"),
            @Result(column = "published_by_id", property = "publishedById"),
            @Result(column = "published_at", property = "publishedAt"),
            @Result(column = "retired_by_type", property = "retiredByType"),
            @Result(column = "retired_by_id", property = "retiredById"),
            @Result(column = "retired_at", property = "retiredAt"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo"),
            @Result(column = "capability_bindings_json", property = "capabilityBindingsJson"),
            @Result(column = "skill_bindings_json", property = "skillBindingsJson")
    })
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentSkillReleaseEntity> selectExactContent(@Param("refs") List<io.saasforge.metadatachange.core.MetadataContentReference> refs);

    @Select("<script>select * from agent_skill_release ${ew.customSqlSegment}</script>")
    @ResultMap("agentSkillReleaseMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentSkillReleaseEntity> selectFresh(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<AgentSkillReleaseEntity> query);

    @Select("<script>select count(*) from agent_skill_release ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    long countFresh(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<AgentSkillReleaseEntity> query);
}
