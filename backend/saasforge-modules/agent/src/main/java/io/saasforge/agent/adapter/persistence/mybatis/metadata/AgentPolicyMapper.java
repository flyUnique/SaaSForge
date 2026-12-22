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
import java.util.Set;

@Mapper
public interface AgentPolicyMapper extends BaseMapper<AgentPolicyEntity> {
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select exists(select 1 from agent_release where app_id=#{appId}
                and tenant_id is not distinct from #{tenantId,jdbcType=BIGINT} and id=#{releaseId}
                and status in ('ACTIVE','STAGED') for share)
            """)
    boolean lockRelease(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("releaseId") Long releaseId);

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select exists(select 1 from agent_capability_version where app_id=#{appId}
                and tenant_id is not distinct from #{tenantId,jdbcType=BIGINT} and id=#{versionId}
                and status in ('ACTIVE','STAGED') for share)
            """)
    boolean lockCapability(@Param("appId") Long appId, @Param("tenantId") Long tenantId, @Param("versionId") Long versionId);

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select 1 from (select pg_advisory_xact_lock(hashtextextended(
                'AGENT_POLICY:' || cast(#{appId} as text) || ':' || coalesce(cast(#{tenantId,jdbcType=BIGINT} as text), 'APP')
                || ':' || #{policyScope} || ':' || coalesce(cast(#{scopeRefId,jdbcType=BIGINT} as text), '-') || ':' || #{policyCode}, 0))) locked
            """)
    int lockExactTarget(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("policyScope") String policyScope, @Param("scopeRefId") Long scopeRefId, @Param("policyCode") String policyCode);


    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select p.id,
                   p.app_id,
                   p.tenant_id,
                   p.policy_scope,
                   p.scope_ref_id,
                   p.policy_code,
                   p.policy_version,
                   p.status,
                   p.execution_enabled,
                   p.minimum_risk_level,
                   p.minimum_approval_mode,
                   p.max_model_turns,
                   p.max_tool_calls,
                   p.max_write_actions,
                   p.max_wall_clock_millis,
                   p.max_input_tokens,
                   p.max_output_tokens,
                   p.max_output_bytes,
                   p.content_hash,
                   p.created_by,
                   p.activated_by,
                   p.activated_at,
                   p.retired_by,
                   p.retired_at,
                   p.created_at,
                   p.updated_at,
                   p.version_no
            from agent_policy p
            where p.id = #{id}
              and p.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and p.tenant_id is null
              </when>
              <otherwise>
              and (p.tenant_id = #{tenantId} or p.tenant_id is null)
              </otherwise>
            </choose>
            </script>
            """)
    @Results(id = "agentPolicyMap", value = {
            @Result(column = "id", property = "id"),
            @Result(column = "app_id", property = "appId"),
            @Result(column = "tenant_id", property = "tenantId"),
            @Result(column = "policy_scope", property = "policyScope"),
            @Result(column = "scope_ref_id", property = "scopeRefId"),
            @Result(column = "policy_code", property = "policyCode"),
            @Result(column = "policy_version", property = "policyVersion"),
            @Result(column = "status", property = "status"),
            @Result(column = "execution_enabled", property = "executionEnabled"),
            @Result(column = "minimum_risk_level", property = "minimumRiskLevel"),
            @Result(column = "minimum_approval_mode", property = "minimumApprovalMode"),
            @Result(column = "max_model_turns", property = "maxModelTurns"),
            @Result(column = "max_tool_calls", property = "maxToolCalls"),
            @Result(column = "max_write_actions", property = "maxWriteActions"),
            @Result(column = "max_wall_clock_millis", property = "maxWallClockMillis"),
            @Result(column = "max_input_tokens", property = "maxInputTokens"),
            @Result(column = "max_output_tokens", property = "maxOutputTokens"),
            @Result(column = "max_output_bytes", property = "maxOutputBytes"),
            @Result(column = "content_hash", property = "contentHash"),
            @Result(column = "created_by", property = "createdBy"),
            @Result(column = "activated_by", property = "activatedBy"),
            @Result(column = "activated_at", property = "activatedAt"),
            @Result(column = "retired_by", property = "retiredBy"),
            @Result(column = "retired_at", property = "retiredAt"),
            @Result(column = "created_at", property = "createdAt"),
            @Result(column = "updated_at", property = "updatedAt"),
            @Result(column = "version_no", property = "versionNo")
    })
    AgentPolicyEntity selectVisibleById(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("id") Long id
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select p.id,
                   p.app_id,
                   p.tenant_id,
                   p.policy_scope,
                   p.scope_ref_id,
                   p.policy_code,
                   p.policy_version,
                   p.status,
                   p.execution_enabled,
                   p.minimum_risk_level,
                   p.minimum_approval_mode,
                   p.max_model_turns,
                   p.max_tool_calls,
                   p.max_write_actions,
                   p.max_wall_clock_millis,
                   p.max_input_tokens,
                   p.max_output_tokens,
                   p.max_output_bytes,
                   p.content_hash,
                   p.created_by,
                   p.activated_by,
                   p.activated_at,
                   p.retired_by,
                   p.retired_at,
                   p.created_at,
                   p.updated_at,
                   p.version_no
            from agent_policy p
            where p.app_id = #{appId}
              and p.status = 'ACTIVE'
              and p.policy_scope = #{policyScope}
              and p.policy_code = #{policyCode}
              and (
                  (#{scopeRefId,jdbcType=BIGINT} is null and p.scope_ref_id is null)
                  or p.scope_ref_id = #{scopeRefId,jdbcType=BIGINT}
              )
            <choose>
              <when test="tenantId == null">
              and p.tenant_id is null
              order by p.id asc
              </when>
              <otherwise>
              and (p.tenant_id = #{tenantId} or p.tenant_id is null)
              order by case when p.tenant_id = #{tenantId} then 0 else 1 end, p.id asc
              </otherwise>
            </choose>
            limit 1
            </script>
            """)
    @ResultMap("agentPolicyMap")
    AgentPolicyEntity selectVisibleActiveByTarget(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("policyScope") String policyScope,
            @Param("scopeRefId") Long scopeRefId,
            @Param("policyCode") String policyCode
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            <script>
            select p.id,
                   p.app_id,
                   p.tenant_id,
                   p.policy_scope,
                   p.scope_ref_id,
                   p.policy_code,
                   p.policy_version,
                   p.status,
                   p.execution_enabled,
                   p.minimum_risk_level,
                   p.minimum_approval_mode,
                   p.max_model_turns,
                   p.max_tool_calls,
                   p.max_write_actions,
                   p.max_wall_clock_millis,
                   p.max_input_tokens,
                   p.max_output_tokens,
                   p.max_output_bytes,
                   p.content_hash,
                   p.created_by,
                   p.activated_by,
                   p.activated_at,
                   p.retired_by,
                   p.retired_at,
                   p.created_at,
                   p.updated_at,
                   p.version_no
            from agent_policy p
            where p.app_id = #{appId}
              and p.id &gt; #{afterIdExclusive}
            <if test="scopeFilters != null and scopeFilters.size() > 0">
              and p.policy_scope in
              <foreach collection="scopeFilters" item="scope" open="(" separator="," close=")">
                #{scope}
              </foreach>
            </if>
            <choose>
              <when test="tenantId == null">
              and p.tenant_id is null
              </when>
              <otherwise>
              and (p.tenant_id = #{tenantId} or p.tenant_id is null)
              </otherwise>
            </choose>
            order by p.id asc
            limit #{limit}
            </script>
            """)
    @ResultMap("agentPolicyMap")
    List<AgentPolicyEntity> selectVisiblePage(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("scopeFilters") Set<String> scopeFilters,
            @Param("afterIdExclusive") long afterIdExclusive,
            @Param("limit") int limit
    );

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select p.* from agent_policy p where p.app_id = #{appId}
              and p.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
              and p.policy_scope = #{policyScope}
              and p.scope_ref_id is not distinct from #{scopeRefId,jdbcType=BIGINT}
              and p.policy_code = #{policyCode}
            order by p.policy_version desc, p.id desc limit #{limit} offset #{offset}
            """)
    @ResultMap("agentPolicyMap")
    List<AgentPolicyEntity> selectExactHistory(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("policyScope") String policyScope, @Param("scopeRefId") Long scopeRefId, @Param("policyCode") String policyCode,
            @Param("offset") int offset, @Param("limit") int limit);

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select count(*) from agent_policy p where p.app_id = #{appId}
              and p.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
              and p.policy_scope = #{policyScope}
              and p.scope_ref_id is not distinct from #{scopeRefId,jdbcType=BIGINT}
              and p.policy_code = #{policyCode}
            """)
    long countExactHistory(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("policyScope") String policyScope, @Param("scopeRefId") Long scopeRefId, @Param("policyCode") String policyCode);

    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    @Select("""
            select p.* from agent_policy p where p.app_id = #{appId}
              and p.tenant_id is not distinct from #{tenantId,jdbcType=BIGINT}
              and p.policy_scope = #{policyScope}
              and p.scope_ref_id is not distinct from #{scopeRefId,jdbcType=BIGINT}
              and p.policy_code = #{policyCode} and p.id = #{id}
            """)
    @ResultMap("agentPolicyMap")
    AgentPolicyEntity selectExactHistoryById(@Param("appId") Long appId, @Param("tenantId") Long tenantId,
            @Param("policyScope") String policyScope, @Param("scopeRefId") Long scopeRefId, @Param("policyCode") String policyCode, @Param("id") Long id);

    @Update("""
            update agent_policy
            set status = 'RETIRED',
                retired_by = #{entity.retiredBy,jdbcType=BIGINT},
                retired_at = #{entity.retiredAt,jdbcType=TIMESTAMP},
                updated_at = #{entity.updatedAt},
                version_no = version_no + 1
            where id = #{entity.id}
              and app_id = #{entity.appId}
              and tenant_id is not distinct from #{entity.tenantId,jdbcType=BIGINT}
              and status = 'ACTIVE' and #{entity.status} = 'RETIRED'
              and version_no = #{expectedVersionNo}
            """)
    int updateStatusIfVersionMatches(
            @Param("entity") AgentPolicyEntity entity,
            @Param("expectedVersionNo") long expectedVersionNo
    );
    @Select("""
            <script>
            select p.id,
                   p.app_id,
                   p.tenant_id,
                   p.policy_scope,
                   p.scope_ref_id,
                   p.policy_code,
                   p.policy_version,
                   p.status,
                   p.content_hash,
                   p.created_by,
                   p.activated_by,
                   p.activated_at,
                   p.retired_by,
                   p.retired_at,
                   p.created_at,
                   p.updated_at,
                   p.version_no
            from agent_policy p
            where p.id = #{id}
              and p.app_id = #{appId}
            <choose>
              <when test="tenantId == null">
              and p.tenant_id is null
              </when>
              <otherwise>
              and (p.tenant_id = #{tenantId} or p.tenant_id is null)
              </otherwise>
            </choose>
            </script>
            """)
    @ResultMap("agentPolicyMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    AgentPolicyEntity selectVisibleByIdDescriptor(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("id") Long id
    );

    @Select("""
            <script>
            select p.id,
                   p.app_id,
                   p.tenant_id,
                   p.policy_scope,
                   p.scope_ref_id,
                   p.policy_code,
                   p.policy_version,
                   p.status,
                   p.content_hash,
                   p.created_by,
                   p.activated_by,
                   p.activated_at,
                   p.retired_by,
                   p.retired_at,
                   p.created_at,
                   p.updated_at,
                   p.version_no
            from agent_policy p
            where p.app_id = #{appId}
              and p.status = 'ACTIVE'
              and p.policy_scope = #{policyScope}
              and p.policy_code = #{policyCode}
              and (
                  (#{scopeRefId,jdbcType=BIGINT} is null and p.scope_ref_id is null)
                  or p.scope_ref_id = #{scopeRefId,jdbcType=BIGINT}
              )
            <choose>
              <when test="tenantId == null">
              and p.tenant_id is null
              order by p.id asc
              </when>
              <otherwise>
              and (p.tenant_id = #{tenantId} or p.tenant_id is null)
              order by case when p.tenant_id = #{tenantId} then 0 else 1 end, p.id asc
              </otherwise>
            </choose>
            limit 1
            </script>
            """)
    @ResultMap("agentPolicyMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    AgentPolicyEntity selectVisibleActiveByTargetDescriptor(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("policyScope") String policyScope,
            @Param("scopeRefId") Long scopeRefId,
            @Param("policyCode") String policyCode
    );

    @Select("""
            <script>
            select p.id,
                   p.app_id,
                   p.tenant_id,
                   p.policy_scope,
                   p.scope_ref_id,
                   p.policy_code,
                   p.policy_version,
                   p.status,
                   p.content_hash,
                   p.created_by,
                   p.activated_by,
                   p.activated_at,
                   p.retired_by,
                   p.retired_at,
                   p.created_at,
                   p.updated_at,
                   p.version_no
            from agent_policy p
            where p.app_id = #{appId}
              and p.id &gt; #{afterIdExclusive}
            <if test="scopeFilters != null and scopeFilters.size() > 0">
              and p.policy_scope in
              <foreach collection="scopeFilters" item="scope" open="(" separator="," close=")">
                #{scope}
              </foreach>
            </if>
            <choose>
              <when test="tenantId == null">
              and p.tenant_id is null
              </when>
              <otherwise>
              and (p.tenant_id = #{tenantId} or p.tenant_id is null)
              </otherwise>
            </choose>
            order by p.id asc
            limit #{limit}
            </script>
            """)
    @ResultMap("agentPolicyMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentPolicyEntity> selectVisiblePageDescriptor(
            @Param("appId") Long appId,
            @Param("tenantId") Long tenantId,
            @Param("scopeFilters") Set<String> scopeFilters,
            @Param("afterIdExclusive") long afterIdExclusive,
            @Param("limit") int limit
    );

    @Select("""
            <script>select r.id, r.app_id, r.tenant_id, r.policy_scope, r.scope_ref_id, r.policy_code, r.policy_version, r.status, r.execution_enabled, r.minimum_risk_level, r.minimum_approval_mode, r.max_model_turns, r.max_tool_calls, r.max_write_actions, r.max_wall_clock_millis, r.max_input_tokens, r.max_output_tokens, r.max_output_bytes, r.content_hash, r.created_by, r.activated_by, r.activated_at, r.retired_by, r.retired_at, r.created_at, r.updated_at, r.version_no from agent_policy r  where
            <foreach collection="refs" item="ref" separator=" or ">
            (r.id=#{ref.versionId} and r.app_id=#{ref.identity.appId} and r.tenant_id is not distinct from #{ref.identity.tenantId,jdbcType=BIGINT}
             and r.policy_code=#{ref.identity.resourceKey} and r.version_no=#{ref.contentRevision}::bigint and r.content_hash=#{ref.contentDigest})
            </foreach></script>
            """)
    @ResultMap("agentPolicyMap")
    @org.apache.ibatis.annotations.Options(useCache = false, flushCache = org.apache.ibatis.annotations.Options.FlushCachePolicy.TRUE)
    List<AgentPolicyEntity> selectExactContent(@Param("refs") List<io.saasforge.metadatachange.core.MetadataContentReference> refs);
}
