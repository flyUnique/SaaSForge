package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface AgentReleaseMapper extends BaseMapper<AgentReleaseEntity> {
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select agent_directory_admit(#{appId},#{tenantId,jdbcType=BIGINT},'DEFINITION',#{id},true,null,null)")
    boolean lockPublicationGraph(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("id") Long id);


    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select exists (
                select 1 from agent_release n cross join lateral
                    agent_version_impacts(n.app_id,n.tenant_id,'AGENT_RELEASE',n.id,n.status='STAGED') i
                where n.app_id=#{appId} and n.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
                  and n.id=#{versionId} and i.blocking
            )
            """)
    boolean hasActiveReferences(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
                                @Param("versionId") Long versionId);

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select count(*) as retained_count, coalesce(max(r.release_no), 0) as max_ordinal,
                   (select s.selected_version_id from agent_metadata_publication_selection s where s.resource_type='AGENT_RELEASE' and s.app_id=#{appId} and s.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT} and s.parent_id=#{parentId}) as selected_id,
                   encode(sha256(convert_to(coalesce(string_agg(encode(sha256(convert_to((to_jsonb(r) || jsonb_build_object(
                       'capability_bindings', (select coalesce(jsonb_agg(to_jsonb(c) order by c.sort_no, c.id), '[]'::jsonb)
                           from agent_release_capability c where c.agent_release_id = r.id),
                       'skill_bindings', (select coalesce(jsonb_agg(to_jsonb(s) order by s.sort_no, s.id), '[]'::jsonb)
                           from agent_release_skill s where s.agent_release_id = r.id)
                   ))::text, 'UTF8')), 'hex'), '' order by r.release_no, r.id), '') || coalesce((select to_jsonb(s)::text from agent_metadata_publication_selection s where s.resource_type='AGENT_RELEASE' and s.app_id=#{appId} and s.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT} and s.parent_id=#{parentId}), ''), 'UTF8')), 'hex') as state_digest
            from agent_release r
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
            select id from agent_release where app_id = #{appId}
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
                   r.created_by,
                   r.published_by,
                   r.published_at,
                   r.retired_by,
                   r.retired_at,
                   r.abandoned_by_type,
                   r.abandoned_by_id,
                   r.abandoned_at,
                   r.abandonment_reference,
                   r.created_at,
                   r.updated_at,
                   r.version_no
            from agent_release r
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
    @Results(id = "agentReleaseMap", value = {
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
            @Result(column = "created_by", property = "createdBy"),
            @Result(column = "published_by", property = "publishedBy"),
            @Result(column = "published_at", property = "publishedAt"),
            @Result(column = "retired_by", property = "retiredBy"),
            @Result(column = "retired_at", property = "retiredAt"),
            @Result(column = "abandoned_by_type", property = "abandonedByType"),
            @Result(column = "abandoned_by_id", property = "abandonedById"),
            @Result(column = "abandoned_at", property = "abandonedAt"),
            @Result(column = "abandonment_reference", property = "abandonmentReference"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo")
    })
    AgentReleaseEntity selectVisibleById(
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
                   r.created_by,
                   r.published_by,
                   r.published_at,
                   r.retired_by,
                   r.retired_at,
                   r.abandoned_by_type,
                   r.abandoned_by_id,
                   r.abandoned_at,
                   r.abandonment_reference,
                   r.created_at,
                   r.updated_at,
                   r.version_no
            from agent_release r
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
    @ResultMap("agentReleaseMap")
    AgentReleaseEntity selectVisibleByDefinitionAndReleaseNo(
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
                   r.created_by,
                   r.published_by,
                   r.published_at,
                   r.retired_by,
                   r.retired_at,
                   r.abandoned_by_type,
                   r.abandoned_by_id,
                   r.abandoned_at,
                   r.abandonment_reference,
                   r.created_at,
                   r.updated_at,
                   r.version_no
            from agent_release r
            where r.definition_id = #{definitionId}
              and r.idempotency_key = #{idempotencyKey}
              and r.app_id = #{appId}
              and r.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
            order by r.id asc
            limit 1
            </script>
            """)
    @ResultMap("agentReleaseMap")
    AgentReleaseEntity selectExactByDefinitionAndIdempotencyKey(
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
                   r.created_by,
                   r.published_by,
                   r.published_at,
                   r.retired_by,
                   r.retired_at,
                   r.abandoned_by_type,
                   r.abandoned_by_id,
                   r.abandoned_at,
                   r.abandonment_reference,
                   r.created_at,
                   r.updated_at,
                   r.version_no
            from agent_release r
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
    @ResultMap("agentReleaseMap")
    List<AgentReleaseEntity> selectVisiblePageByDefinition(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("definitionId") Long definitionId,
            @Param("beforeReleaseNoExclusive") Integer beforeReleaseNoExclusive,
            @Param("limit") int limit
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select r.id, r.app_id, r.tenant_id, r.created_at
            from agent_release r
            where r.status = 'STAGED'
              and r.created_at < #{createdBefore}
              and (r.created_at > #{afterCreatedAt}
                   or (r.created_at = #{afterCreatedAt} and r.id > #{afterReleaseIdExclusive}))
            order by r.created_at asc, r.id asc
            limit #{limit}
            """)
    @Results(id = "agentStagedReleaseCandidateMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "app_id", property = "appId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "created_at", property = "createdAt")
    })
    List<AgentReleaseEntity> selectStagedCandidates(
            @Param("createdBefore") java.time.Instant createdBefore,
            @Param("afterCreatedAt") java.time.Instant afterCreatedAt,
            @Param("afterReleaseIdExclusive") long afterReleaseIdExclusive,
            @Param("limit") int limit
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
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
                   r.created_by,
                   r.published_by,
                   r.published_at,
                   r.retired_by,
                   r.retired_at,
                   r.abandoned_by_type,
                   r.abandoned_by_id,
                   r.abandoned_at,
                   r.abandonment_reference,
                   r.created_at,
                   r.updated_at,
                   r.version_no
            from agent_release r
            where r.id = #{id}
              and r.app_id = #{appId}
              and r.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
            for update
            """)
    @ResultMap("agentReleaseMap")
    AgentReleaseEntity selectExactByIdForUpdate(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("id") Long id
    );

    @Update("""
            update agent_release
            set status = #{entity.status},
                published_by = #{entity.publishedBy,jdbcType=BIGINT},
                published_at = #{entity.publishedAt,jdbcType=TIMESTAMP},
                retired_by = #{entity.retiredBy,jdbcType=BIGINT},
                retired_at = #{entity.retiredAt,jdbcType=TIMESTAMP},
                abandoned_by_type = #{entity.abandonedByType,jdbcType=VARCHAR},
                abandoned_by_id = #{entity.abandonedById,jdbcType=BIGINT},
                abandoned_at = #{entity.abandonedAt,jdbcType=TIMESTAMP},
                abandonment_reference = #{entity.abandonmentReference,jdbcType=VARCHAR},
                updated_at = #{entity.updatedAt},
                version_no = version_no + 1
            where id = #{entity.id}
              and app_id = #{entity.appId}
              and tenant_id is not distinct from #{entity.tenantId,jdbcType=BIGINT}
              and version_no = #{expectedVersionNo}
            """)
    int updateStatusIfVersionMatches(
            @Param("entity") AgentReleaseEntity entity,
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
                   r.created_by,
                   r.published_by,
                   r.published_at,
                   r.retired_by,
                   r.retired_at,
                   r.abandoned_by_type,
                   r.abandoned_by_id,
                   r.abandoned_at,
                   r.abandonment_reference,
                   r.created_at,
                   r.updated_at,
                   r.version_no,
                   encode(sha256(convert_to((select coalesce(jsonb_agg(jsonb_build_object('capabilityVersionId',b.capability_version_id,'capabilityRef',jsonb_build_object('capabilityCode',c.capability_code,'capabilityVersion',v.capability_version),'riskLevel',v.risk_level,'minimumApprovalMode',v.minimum_approval_mode) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_release_capability b join agent_capability_version v on v.id=b.capability_version_id and v.app_id=b.app_id join agent_capability c on c.id=v.capability_id and c.app_id=v.app_id where b.agent_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id) || ':' || (select coalesce(jsonb_agg(jsonb_build_object('skillReleaseId',b.skill_release_id,'skillRef',jsonb_build_object('skillCode',b.skill_code,'releaseNo',b.skill_release_no),'contentHash',b.skill_content_hash) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_release_skill b where b.agent_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id), 'UTF8')), 'hex') as dependency_digest
            from agent_release r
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
    @ResultMap("agentReleaseMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    AgentReleaseEntity selectVisibleByIdDescriptor(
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
                   r.created_by,
                   r.published_by,
                   r.published_at,
                   r.retired_by,
                   r.retired_at,
                   r.abandoned_by_type,
                   r.abandoned_by_id,
                   r.abandoned_at,
                   r.abandonment_reference,
                   r.created_at,
                   r.updated_at,
                   r.version_no,
                   encode(sha256(convert_to((select coalesce(jsonb_agg(jsonb_build_object('capabilityVersionId',b.capability_version_id,'capabilityRef',jsonb_build_object('capabilityCode',c.capability_code,'capabilityVersion',v.capability_version),'riskLevel',v.risk_level,'minimumApprovalMode',v.minimum_approval_mode) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_release_capability b join agent_capability_version v on v.id=b.capability_version_id and v.app_id=b.app_id join agent_capability c on c.id=v.capability_id and c.app_id=v.app_id where b.agent_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id) || ':' || (select coalesce(jsonb_agg(jsonb_build_object('skillReleaseId',b.skill_release_id,'skillRef',jsonb_build_object('skillCode',b.skill_code,'releaseNo',b.skill_release_no),'contentHash',b.skill_content_hash) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_release_skill b where b.agent_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id), 'UTF8')), 'hex') as dependency_digest
            from agent_release r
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
    @ResultMap("agentReleaseMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    AgentReleaseEntity selectVisibleByDefinitionAndReleaseNoDescriptor(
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
                   r.created_by,
                   r.published_by,
                   r.published_at,
                   r.retired_by,
                   r.retired_at,
                   r.abandoned_by_type,
                   r.abandoned_by_id,
                   r.abandoned_at,
                   r.abandonment_reference,
                   r.created_at,
                   r.updated_at,
                   r.version_no,
                   encode(sha256(convert_to((select coalesce(jsonb_agg(jsonb_build_object('capabilityVersionId',b.capability_version_id,'capabilityRef',jsonb_build_object('capabilityCode',c.capability_code,'capabilityVersion',v.capability_version),'riskLevel',v.risk_level,'minimumApprovalMode',v.minimum_approval_mode) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_release_capability b join agent_capability_version v on v.id=b.capability_version_id and v.app_id=b.app_id join agent_capability c on c.id=v.capability_id and c.app_id=v.app_id where b.agent_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id) || ':' || (select coalesce(jsonb_agg(jsonb_build_object('skillReleaseId',b.skill_release_id,'skillRef',jsonb_build_object('skillCode',b.skill_code,'releaseNo',b.skill_release_no),'contentHash',b.skill_content_hash) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_release_skill b where b.agent_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id), 'UTF8')), 'hex') as dependency_digest
            from agent_release r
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
    @ResultMap("agentReleaseMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentReleaseEntity> selectVisiblePageByDefinitionDescriptor(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("definitionId") Long definitionId,
            @Param("beforeReleaseNoExclusive") Integer beforeReleaseNoExclusive,
            @Param("limit") int limit
    );

    @Select("""
            <script>select r.id, r.app_id, r.tenant_id, r.definition_id, r.release_no, r.idempotency_key, r.request_hash, r.status, r.content_payload::text as content_payload, r.content_hash, r.validated_at, r.created_by, r.published_by, r.published_at, r.retired_by, r.retired_at, r.abandoned_by_type, r.abandoned_by_id, r.abandoned_at, r.abandonment_reference, r.created_at, r.updated_at, r.version_no, (select coalesce(jsonb_agg(jsonb_build_object('capabilityVersionId',b.capability_version_id,'capabilityRef',jsonb_build_object('capabilityCode',c.capability_code,'capabilityVersion',v.capability_version),'riskLevel',v.risk_level,'minimumApprovalMode',v.minimum_approval_mode) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_release_capability b join agent_capability_version v on v.id=b.capability_version_id and v.app_id=b.app_id join agent_capability c on c.id=v.capability_id and c.app_id=v.app_id where b.agent_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id) as capability_bindings_json, (select coalesce(jsonb_agg(jsonb_build_object('skillReleaseId',b.skill_release_id,'skillRef',jsonb_build_object('skillCode',b.skill_code,'releaseNo',b.skill_release_no),'contentHash',b.skill_content_hash) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_release_skill b where b.agent_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id) as skill_bindings_json, encode(sha256(convert_to((select coalesce(jsonb_agg(jsonb_build_object('capabilityVersionId',b.capability_version_id,'capabilityRef',jsonb_build_object('capabilityCode',c.capability_code,'capabilityVersion',v.capability_version),'riskLevel',v.risk_level,'minimumApprovalMode',v.minimum_approval_mode) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_release_capability b join agent_capability_version v on v.id=b.capability_version_id and v.app_id=b.app_id join agent_capability c on c.id=v.capability_id and c.app_id=v.app_id where b.agent_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id) || ':' || (select coalesce(jsonb_agg(jsonb_build_object('skillReleaseId',b.skill_release_id,'skillRef',jsonb_build_object('skillCode',b.skill_code,'releaseNo',b.skill_release_no),'contentHash',b.skill_content_hash) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_release_skill b where b.agent_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id), 'UTF8')), 'hex') as dependency_digest from agent_release r  where
            <foreach collection="refs" item="ref" separator=" or ">
            (r.id=#{ref.versionId} and r.app_id=#{ref.identity.appId} and r.tenant_id is not distinct from #{ref.identity.tenantId,jdbcType=BIGINT}
             and r.definition_id=#{ref.identity.resourceKey}::bigint and r.version_no=#{ref.contentRevision}::bigint and r.content_hash=#{ref.contentDigest} and encode(sha256(convert_to((select coalesce(jsonb_agg(jsonb_build_object('capabilityVersionId',b.capability_version_id,'capabilityRef',jsonb_build_object('capabilityCode',c.capability_code,'capabilityVersion',v.capability_version),'riskLevel',v.risk_level,'minimumApprovalMode',v.minimum_approval_mode) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_release_capability b join agent_capability_version v on v.id=b.capability_version_id and v.app_id=b.app_id join agent_capability c on c.id=v.capability_id and c.app_id=v.app_id where b.agent_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id) || ':' || (select coalesce(jsonb_agg(jsonb_build_object('skillReleaseId',b.skill_release_id,'skillRef',jsonb_build_object('skillCode',b.skill_code,'releaseNo',b.skill_release_no),'contentHash',b.skill_content_hash) order by b.sort_no,b.id),'[]'::jsonb)::text from agent_release_skill b where b.agent_release_id=r.id and b.app_id=r.app_id and b.tenant_id is not distinct from r.tenant_id), 'UTF8')), 'hex')=#{ref.dependencyDigest})
            </foreach></script>
            """)
    @Results(id = "agentReleaseMapNative", value = {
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
            @Result(column = "created_by", property = "createdBy"),
            @Result(column = "published_by", property = "publishedBy"),
            @Result(column = "published_at", property = "publishedAt"),
            @Result(column = "retired_by", property = "retiredBy"),
            @Result(column = "retired_at", property = "retiredAt"),
            @Result(column = "abandoned_by_type", property = "abandonedByType"),
            @Result(column = "abandoned_by_id", property = "abandonedById"),
            @Result(column = "abandoned_at", property = "abandonedAt"),
            @Result(column = "abandonment_reference", property = "abandonmentReference"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo"),
            @Result(column = "capability_bindings_json", property = "capabilityBindingsJson"),
            @Result(column = "skill_bindings_json", property = "skillBindingsJson")
    })
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentReleaseEntity> selectExactContent(@Param("refs") List<io.saasforge.metadatachange.core.MetadataContentReference> refs);

    @Select("<script>select * from agent_release ${ew.customSqlSegment}</script>")
    @ResultMap("agentReleaseMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentReleaseEntity> selectFresh(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<AgentReleaseEntity> query);

    @Select("<script>select count(*) from agent_release ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    long countFresh(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<AgentReleaseEntity> query);
}
