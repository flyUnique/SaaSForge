package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.core.skill.AgentSkillAction;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository.Fact;
import io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository.Key;
import io.saasforge.agent.port.metadata.AgentSkillLifecycleRepository.Receipt;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

@Mapper
public interface AgentSkillLifecycleMapper {

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("select pg_advisory_xact_lock(hashtextextended(#{namespace}, 0))")
    Object lockRequest(@Param("namespace") String namespace);

    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    @Select("""
            select id, action_type, definition_id, release_id, result_version_no, request_hash, occurred_at
              from agent_skill_lifecycle_action
             where app_id = #{key.owner.appId}
               and tenant_id is not distinct from #{key.owner.tenantId,jdbcType=BIGINT}
               and operation_tenant_id = #{key.operationTenantId} and actor_type = 'SYS_USER'
               and actor_id = #{key.actorId} and idempotency_key = #{key.idempotencyKey}
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "action_type", javaType = AgentSkillAction.class),
            @Arg(column = "definition_id", javaType = Long.class),
            @Arg(column = "release_id", javaType = Long.class),
            @Arg(column = "result_version_no", javaType = long.class),
            @Arg(column = "request_hash", javaType = String.class),
            @Arg(column = "occurred_at", javaType = Instant.class)
    })
    Receipt find(@Param("key") Key key);

    @Insert("""
            insert into agent_skill_lifecycle_action (
                id, app_id, tenant_id, operation_tenant_id, actor_type, actor_id, action_type,
                definition_id, skill_code, release_id, expected_version_no, result_version_no,
                reason, idempotency_key, request_hash, impact_snapshot, trace_id, occurred_at
            ) values (
                #{f.receipt.operationId}, #{f.key.owner.appId}, #{f.key.owner.tenantId,jdbcType=BIGINT},
                #{f.key.operationTenantId}, #{f.actorType}, #{f.key.actorId}, #{f.receipt.action},
                #{f.receipt.definitionId}, #{f.skillCode}, #{f.receipt.releaseId,jdbcType=BIGINT},
                #{f.expectedVersionNo}, #{f.receipt.versionNo}, #{f.reason}, #{f.key.idempotencyKey},
                #{f.receipt.requestHash}, cast(#{f.impactJson} as jsonb), #{f.traceId}, #{f.receipt.occurredAt}
            )
            """)
    int append(@Param("f") Fact fact);

    @Update("""
            update agent_skill_release
               set status='ABANDONED', updated_at=#{occurredAt}, version_no=version_no+1
             where app_id=#{r.scope.appId} and tenant_id is not distinct from #{r.scope.tenantId,jdbcType=BIGINT}
               and definition_id=#{r.definitionId} and id=#{r.id} and version_no=#{r.versionNo} and status='STAGED'
            """)
    int abandonStaged(@Param("r") AgentSkillRelease release, @Param("occurredAt") Instant occurredAt);

    // All draft, Agent, skill and execution bindings address immutable release IDs.
    // Never deleting any release protects the entire binding history. Selection and
    // installation records can also predate the first release and must be checked by key.
    @Delete("""
            delete from agent_skill_definition d
             where d.id = #{d.id} and d.app_id = #{d.scope.appId}
               and d.tenant_id is not distinct from #{d.scope.tenantId,jdbcType=BIGINT}
               and d.skill_code = #{d.code} and d.version_no = #{expectedVersionNo} and d.last_release_no = 0
               and not exists (
                   select 1 from agent_skill_release r where r.app_id = d.app_id
                    and r.tenant_id is not distinct from d.tenant_id and r.definition_id = d.id)
               and not exists (
                   select 1 from agent_metadata_publication_selection s where s.app_id = d.app_id
                    and s.tenant_id is not distinct from d.tenant_id and s.resource_type = 'AGENT_SKILL_RELEASE'
                    and (s.parent_id = d.id or s.resource_code = d.skill_code))
               and not exists (
                   select 1 from agent_metadata_installation_publication p where p.app_id = d.app_id
                    and p.tenant_id is not distinct from d.tenant_id and p.resource_type = 'AGENT_SKILL_RELEASE'
                    and (p.parent_id = d.id or p.resource_code = d.skill_code))
               and not exists (
                   select 1 from metadata_native_installation_action a where a.owner_app_id = d.app_id
                    and a.owner_scope = #{d.scope.scope} and a.owner_tenant_id is not distinct from d.tenant_id
                    and a.resource_type = 'AGENT_SKILL_RELEASE' and a.resource_code = d.skill_code)
               and not exists (
                   select 1 from agent_skill_lifecycle_action l where l.app_id = d.app_id
                    and l.tenant_id is not distinct from d.tenant_id and l.definition_id = d.id)
            """)
    int deleteEmptyDefinition(@Param("d") AgentSkillDefinition definition,
            @Param("expectedVersionNo") long expectedVersionNo);
}
