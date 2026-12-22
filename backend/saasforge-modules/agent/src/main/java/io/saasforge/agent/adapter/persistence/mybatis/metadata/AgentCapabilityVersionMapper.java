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
public interface AgentCapabilityVersionMapper extends BaseMapper<AgentCapabilityVersionEntity> {
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("select agent_directory_admit(#{appId},#{tenantId,jdbcType=BIGINT},'CAPABILITY',#{id},true,null,null)")
    boolean lockPublicationGraph(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("id") Long id);


    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select exists (
                select 1 from agent_capability_version n cross join lateral
                    agent_version_impacts(n.app_id,n.tenant_id,'AGENT_CAPABILITY',n.id,n.status='STAGED') i
                where n.app_id=#{appId} and n.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
                  and n.id=#{versionId} and i.blocking
            )
            """)
    boolean hasActiveReferences(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
                                @Param("versionId") Long versionId);

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select 'AGENT_RELEASE' as resource_type, r.app_id, r.tenant_id, d.agent_code as resource_code, r.id as version_id
            from agent_release_capability b join agent_release r on r.id=b.agent_release_id and r.app_id=b.app_id
            join agent_definition d on d.id=r.definition_id and d.app_id=r.app_id
            where b.app_id=#{appId} and b.capability_version_id=#{versionId} and r.status='ACTIVE'
            union
            select 'AGENT_SKILL_RELEASE', r.app_id, r.tenant_id, d.skill_code, r.id
            from agent_skill_release_capability b join agent_skill_release r on r.id=b.skill_release_id and r.app_id=b.app_id
            join agent_skill_definition d on d.id=r.definition_id and d.app_id=r.app_id
            where b.app_id=#{appId} and b.capability_version_id=#{versionId} and r.status='ACTIVE'
            union
            select 'AGENT_CAPABILITY', r.app_id, r.tenant_id, d.capability_code, r.id
            from agent_capability_version r join agent_capability d on d.id=r.capability_id and d.app_id=r.app_id
            where r.app_id=#{appId} and r.compensation_capability_version_id=#{versionId} and r.status='ACTIVE'
            union
            select 'AGENT_POLICY', p.app_id, p.tenant_id, p.policy_code, p.id
            from agent_policy p where p.app_id=#{appId} and p.policy_scope='CAPABILITY' and p.scope_ref_id=#{versionId} and p.status='ACTIVE'
            order by resource_type, app_id, tenant_id, resource_code, version_id limit 1001
            """)
    @org.apache.ibatis.annotations.ConstructorArgs({
            @org.apache.ibatis.annotations.Arg(column = "resource_type", javaType = String.class),
            @org.apache.ibatis.annotations.Arg(column = "app_id", javaType = Long.class),
            @org.apache.ibatis.annotations.Arg(column = "tenant_id", javaType = Long.class),
            @org.apache.ibatis.annotations.Arg(column = "resource_code", javaType = String.class),
            @org.apache.ibatis.annotations.Arg(column = "version_id", javaType = Long.class)
    })
    List<io.saasforge.agent.port.metadata.AgentActiveVersionReference> activeVersionReferences(@Param("appId") Long appId, @Param("versionId") Long versionId);

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select count(*) as retained_count, coalesce(max(r.capability_version), 0) as max_ordinal,
                   (select s.selected_version_id from agent_metadata_publication_selection s where s.resource_type='AGENT_CAPABILITY' and s.app_id=#{appId} and s.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT} and s.parent_id=#{parentId}) as selected_id,
                   encode(sha256(convert_to(coalesce(string_agg(encode(sha256(convert_to(to_jsonb(r)::text, 'UTF8')), 'hex'),
                       '' order by r.capability_version, r.id), '') || coalesce((select to_jsonb(s)::text from agent_metadata_publication_selection s where s.resource_type='AGENT_CAPABILITY' and s.app_id=#{appId} and s.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT} and s.parent_id=#{parentId}), ''), 'UTF8')), 'hex') as state_digest
            from agent_capability_version r where r.app_id = #{appId}
              and r.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT} and r.capability_id = #{parentId}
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
            select id from agent_capability_version where app_id = #{appId}
              and tenant_id is not distinct from #{tenantId,jdbcType=BIGINT} and capability_id = #{parentId}
            order by id for update
            """)
    List<Long> lockExactHistory(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("parentId") Long parentId);

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select v.id,
                   v.app_id,
                   v.tenant_id,
                   v.capability_id,
                   v.capability_version,
                   v.capability_kind,
                   v.execution_target,
                   v.status,
                   v.input_schema::text as input_schema,
                   v.output_schema::text as output_schema,
                   v.data_classification,
                   v.required_permissions::text as required_permissions,
                   v.allowed_principal_types::text as allowed_principal_types,
                   v.allowed_authentication_methods::text as allowed_authentication_methods,
                   v.audiences::text as audiences,
                   v.risk_level,
                   v.minimum_approval_mode,
                   v.idempotency_mode,
                   v.retry_policy_payload::text as retry_policy_payload,
                   v.cost_model_payload::text as cost_model_payload,
                   v.timeout_millis,
                   v.max_input_bytes,
                   v.max_output_bytes,
                   v.compensation_capability_version_id,
                   v.content_hash,
                   v.created_by,
                   v.published_at,
                   v.retired_by,
                   v.retired_at,
                   v.created_at,
                   v.updated_at,
                   v.version_no,
                   c.capability_code
            from agent_capability_version v
            join agent_capability c
              on c.id = v.capability_id
             and c.app_id = v.app_id
            where v.id = #{id}
              and v.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and v.tenant_id is null
              </when>
              <otherwise>
              and (v.tenant_id = #{tenantId} or v.tenant_id is null)
              </otherwise>
            </choose>
            </script>
            """)
    @Results(id = "agentCapabilityVersionMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "app_id", property = "appId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "capability_id", property = "capabilityId"),
            @Result(column = "capability_version", property = "capabilityVersion"),
            @Result(column = "capability_kind", property = "capabilityKind"),
            @Result(column = "execution_target", property = "executionTarget"),
            @Result(column = "status", property = "status"),
            @Result(column = "input_schema", property = "inputSchema", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "output_schema", property = "outputSchema", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "data_classification", property = "dataClassification"),
            @Result(column = "required_permissions", property = "requiredPermissions", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "allowed_principal_types", property = "allowedPrincipalTypes", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "allowed_authentication_methods", property = "allowedAuthenticationMethods", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "audiences", property = "audiences", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "risk_level", property = "riskLevel"),
            @Result(column = "minimum_approval_mode", property = "minimumApprovalMode"),
            @Result(column = "idempotency_mode", property = "idempotencyMode"),
            @Result(column = "retry_policy_payload", property = "retryPolicyPayload", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "cost_model_payload", property = "costModelPayload", typeHandler = JsonbStringTypeHandler.class),
            @Result(column = "timeout_millis", property = "timeoutMillis"),
            @Result(column = "max_input_bytes", property = "maxInputBytes"),
            @Result(column = "max_output_bytes", property = "maxOutputBytes"),
            @Result(column = "compensation_capability_version_id", property = "compensationCapabilityVersionId"),
            @Result(column = "content_hash", property = "contentHash"),
            @Result(column = "created_by", property = "createdBy"),
            @Result(column = "published_at", property = "publishedAt"),
            @Result(column = "retired_by", property = "retiredBy"),
            @Result(column = "retired_at", property = "retiredAt"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo"),
            @Result(column = "capability_code", property = "capabilityCode")
    })
    AgentCapabilityVersionEntity selectVisibleById(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("id") Long id
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select * from (
            select v.id,
                   v.app_id,
                   v.tenant_id,
                   v.capability_id,
                   v.capability_version,
                   v.capability_kind,
                   v.execution_target,
                   v.status,
                   v.input_schema::text as input_schema,
                   v.output_schema::text as output_schema,
                   v.data_classification,
                   v.required_permissions::text as required_permissions,
                   v.allowed_principal_types::text as allowed_principal_types,
                   v.allowed_authentication_methods::text as allowed_authentication_methods,
                   v.audiences::text as audiences,
                   v.risk_level,
                   v.minimum_approval_mode,
                   v.idempotency_mode,
                   v.retry_policy_payload::text as retry_policy_payload,
                   v.cost_model_payload::text as cost_model_payload,
                   v.timeout_millis,
                   v.max_input_bytes,
                   v.max_output_bytes,
                   v.compensation_capability_version_id,
                   v.content_hash,
                   v.created_by,
                   v.published_at,
                   v.retired_by,
                   v.retired_at,
                   v.created_at,
                   v.updated_at,
                   v.version_no,
                   c.capability_code, c.status as parent_status
            from agent_capability_version v
            join agent_capability c
              on c.id = v.capability_id
             and c.app_id = v.app_id
            where c.capability_code = #{capabilityCode}
              and v.capability_version = #{capabilityVersion}
              and v.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and v.tenant_id is null
              order by v.id asc
              </when>
              <otherwise>
              and (v.tenant_id = #{tenantId} or v.tenant_id is null)
              order by case when v.tenant_id = #{tenantId} then 0 else 1 end, v.id asc
              </otherwise>
            </choose>
            limit 1
            ) chosen where parent_status='ACTIVE'
            </script>
            """)
    @ResultMap("agentCapabilityVersionMap")
    AgentCapabilityVersionEntity selectVisibleByRef(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("capabilityCode") String capabilityCode,
            @Param("capabilityVersion") int capabilityVersion
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select v.id,
                   v.app_id,
                   v.tenant_id,
                   v.capability_id,
                   v.capability_version,
                   v.capability_kind,
                   v.execution_target,
                   v.status,
                   v.input_schema::text as input_schema,
                   v.output_schema::text as output_schema,
                   v.data_classification,
                   v.required_permissions::text as required_permissions,
                   v.allowed_principal_types::text as allowed_principal_types,
                   v.allowed_authentication_methods::text as allowed_authentication_methods,
                   v.audiences::text as audiences,
                   v.risk_level,
                   v.minimum_approval_mode,
                   v.idempotency_mode,
                   v.retry_policy_payload::text as retry_policy_payload,
                   v.cost_model_payload::text as cost_model_payload,
                   v.timeout_millis,
                   v.max_input_bytes,
                   v.max_output_bytes,
                   v.compensation_capability_version_id,
                   v.content_hash,
                   v.created_by,
                   v.published_at,
                   v.retired_by,
                   v.retired_at,
                   v.created_at,
                   v.updated_at,
                   v.version_no,
                   c.capability_code
            from agent_capability_version v
            join agent_capability c
              on c.id = v.capability_id
             and c.app_id = v.app_id
            where v.id in
            <foreach collection="ids" item="id" open="(" separator="," close=")">
              #{id}
            </foreach>
              and v.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and v.tenant_id is null
              </when>
              <otherwise>
              and (v.tenant_id = #{tenantId} or v.tenant_id is null)
              </otherwise>
            </choose>
            </script>
            """)
    @ResultMap("agentCapabilityVersionMap")
    List<AgentCapabilityVersionEntity> selectVisibleByIds(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("ids") List<Long> ids
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select v.id,
                   v.app_id,
                   v.tenant_id,
                   v.capability_id,
                   v.capability_version,
                   v.capability_kind,
                   v.execution_target,
                   v.status,
                   v.input_schema::text as input_schema,
                   v.output_schema::text as output_schema,
                   v.data_classification,
                   v.required_permissions::text as required_permissions,
                   v.allowed_principal_types::text as allowed_principal_types,
                   v.allowed_authentication_methods::text as allowed_authentication_methods,
                   v.audiences::text as audiences,
                   v.risk_level,
                   v.minimum_approval_mode,
                   v.idempotency_mode,
                   v.retry_policy_payload::text as retry_policy_payload,
                   v.cost_model_payload::text as cost_model_payload,
                   v.timeout_millis,
                   v.max_input_bytes,
                   v.max_output_bytes,
                   v.compensation_capability_version_id,
                   v.content_hash,
                   v.created_by,
                   v.published_at,
                   v.retired_by,
                   v.retired_at,
                   v.created_at,
                   v.updated_at,
                   v.version_no,
                   c.capability_code
            from agent_capability_version v
            join agent_capability c
              on c.id = v.capability_id
             and c.app_id = v.app_id
            where v.app_id = #{appId}
              and v.status = 'ACTIVE' and c.status = 'ACTIVE'
              and v.id &gt; #{afterIdExclusive}
            <choose>
              <when test="tenantId == null">
              and v.tenant_id is null
              </when>
              <otherwise>
              and (v.tenant_id = #{tenantId} or v.tenant_id is null)
              </otherwise>
            </choose>
            order by v.id asc
            limit #{limit}
            </script>
            """)
    @ResultMap("agentCapabilityVersionMap")
    List<AgentCapabilityVersionEntity> selectVisiblePublishedPage(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("afterIdExclusive") long afterIdExclusive,
            @Param("limit") int limit
    );

    @Update("""
            update agent_capability_version
            set status = #{entity.status},
                published_at = #{entity.publishedAt,jdbcType=TIMESTAMP},
                retired_by = #{entity.retiredBy,jdbcType=BIGINT},
                retired_at = #{entity.retiredAt,jdbcType=TIMESTAMP},
                updated_at = #{entity.updatedAt},
                version_no = version_no + 1
            where id = #{entity.id}
              and app_id = #{entity.appId}
              and tenant_id is not distinct from #{entity.tenantId,jdbcType=BIGINT}
              and version_no = #{expectedVersionNo}
            """)
    int updateStatusIfVersionMatches(
            @Param("entity") AgentCapabilityVersionEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
    @Select("""
            <script>
            select v.id,
                   v.app_id,
                   v.tenant_id,
                   v.capability_id,
                   v.capability_version,
                   v.status,
                   v.content_hash,
                   v.created_by,
                   v.published_at,
                   v.retired_by,
                   v.retired_at,
                   v.created_at,
                   v.updated_at,
                   v.version_no,
                   c.capability_code
            from agent_capability_version v
            join agent_capability c
              on c.id = v.capability_id
             and c.app_id = v.app_id
            where v.id = #{id}
              and v.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and v.tenant_id is null
              </when>
              <otherwise>
              and (v.tenant_id = #{tenantId} or v.tenant_id is null)
              </otherwise>
            </choose>
            </script>
            """)
    @ResultMap("agentCapabilityVersionMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    AgentCapabilityVersionEntity selectVisibleByIdDescriptor(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("id") Long id
    );

    @Select("""
            <script>
            select * from (
            select v.id,
                   v.app_id,
                   v.tenant_id,
                   v.capability_id,
                   v.capability_version,
                   v.status,
                   v.content_hash,
                   v.created_by,
                   v.published_at,
                   v.retired_by,
                   v.retired_at,
                   v.created_at,
                   v.updated_at,
                   v.version_no,
                   c.capability_code, c.status as parent_status
            from agent_capability_version v
            join agent_capability c
              on c.id = v.capability_id
             and c.app_id = v.app_id
            where c.capability_code = #{capabilityCode}
              and v.capability_version = #{capabilityVersion}
              and v.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and v.tenant_id is null
              order by v.id asc
              </when>
              <otherwise>
              and (v.tenant_id = #{tenantId} or v.tenant_id is null)
              order by case when v.tenant_id = #{tenantId} then 0 else 1 end, v.id asc
              </otherwise>
            </choose>
            limit 1
            ) chosen where parent_status='ACTIVE'
            </script>
            """)
    @ResultMap("agentCapabilityVersionMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    AgentCapabilityVersionEntity selectVisibleByRefDescriptor(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("capabilityCode") String capabilityCode,
            @Param("capabilityVersion") int capabilityVersion
    );

    @Select("""
            <script>
            select v.id,
                   v.app_id,
                   v.tenant_id,
                   v.capability_id,
                   v.capability_version,
                   v.status,
                   v.content_hash,
                   v.created_by,
                   v.published_at,
                   v.retired_by,
                   v.retired_at,
                   v.created_at,
                   v.updated_at,
                   v.version_no,
                   c.capability_code
            from agent_capability_version v
            join agent_capability c
              on c.id = v.capability_id
             and c.app_id = v.app_id
            where v.id in
            <foreach collection="ids" item="id" open="(" separator="," close=")">
              #{id}
            </foreach>
              and v.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and v.tenant_id is null
              </when>
              <otherwise>
              and (v.tenant_id = #{tenantId} or v.tenant_id is null)
              </otherwise>
            </choose>
            </script>
            """)
    @ResultMap("agentCapabilityVersionMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentCapabilityVersionEntity> selectVisibleByIdsDescriptor(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("ids") List<Long> ids
    );

    @Select("""
            <script>
            select v.id,
                   v.app_id,
                   v.tenant_id,
                   v.capability_id,
                   v.capability_version,
                   v.status,
                   v.content_hash,
                   v.created_by,
                   v.published_at,
                   v.retired_by,
                   v.retired_at,
                   v.created_at,
                   v.updated_at,
                   v.version_no,
                   c.capability_code
            from agent_capability_version v
            join agent_capability c
              on c.id = v.capability_id
             and c.app_id = v.app_id
            where v.app_id = #{appId}
              and v.status = 'ACTIVE' and c.status = 'ACTIVE'
              and v.id &gt; #{afterIdExclusive}
            <choose>
              <when test="tenantId == null">
              and v.tenant_id is null
              </when>
              <otherwise>
              and (v.tenant_id = #{tenantId} or v.tenant_id is null)
              </otherwise>
            </choose>
            order by v.id asc
            limit #{limit}
            </script>
            """)
    @ResultMap("agentCapabilityVersionMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentCapabilityVersionEntity> selectVisiblePublishedPageDescriptor(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("afterIdExclusive") long afterIdExclusive,
            @Param("limit") int limit
    );

    @Select("""
            <script>select r.id, r.app_id, r.tenant_id, r.capability_id, r.capability_version, r.capability_kind, r.execution_target, r.status, r.input_schema::text as input_schema, r.output_schema::text as output_schema, r.data_classification, r.required_permissions::text as required_permissions, r.allowed_principal_types::text as allowed_principal_types, r.allowed_authentication_methods::text as allowed_authentication_methods, r.audiences::text as audiences, r.risk_level, r.minimum_approval_mode, r.idempotency_mode, r.retry_policy_payload::text as retry_policy_payload, r.cost_model_payload::text as cost_model_payload, r.timeout_millis, r.max_input_bytes, r.max_output_bytes, r.compensation_capability_version_id, r.content_hash, r.created_by, r.published_at, r.retired_by, r.retired_at, r.created_at, r.updated_at, r.version_no, c.capability_code from agent_capability_version r join agent_capability c on c.id=r.capability_id and c.app_id=r.app_id where
            <foreach collection="refs" item="ref" separator=" or ">
            (r.id=#{ref.versionId} and r.app_id=#{ref.identity.appId} and r.tenant_id is not distinct from #{ref.identity.tenantId,jdbcType=BIGINT}
             and c.capability_code=#{ref.identity.resourceKey} and r.version_no=#{ref.contentRevision}::bigint and r.content_hash=#{ref.contentDigest})
            </foreach></script>
            """)
    @ResultMap("agentCapabilityVersionMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentCapabilityVersionEntity> selectExactContent(@Param("refs") List<io.saasforge.metadatachange.core.MetadataContentReference> refs);

    @Select("<script>select * from (select v.*, c.capability_code from agent_capability_version v join agent_capability c on c.id=v.capability_id and c.app_id=v.app_id) native ${ew.customSqlSegment}</script>")
    @ResultMap("agentCapabilityVersionMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentCapabilityVersionEntity> selectFresh(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<AgentCapabilityVersionEntity> query);

    @Select("<script>select count(*) from (select v.*, c.capability_code from agent_capability_version v join agent_capability c on c.id=v.capability_id and c.app_id=v.app_id) native ${ew.customSqlSegment}</script>")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    long countFresh(@Param("ew") com.baomidou.mybatisplus.core.conditions.Wrapper<AgentCapabilityVersionEntity> query);
}
