package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface AgentPublicationSelectionMapper {
    @Select("select pg_advisory_xact_lock(hashtextextended(#{namespace}, 0))")
    Object lock(@Param("namespace") String namespace);
    @Select("""
            select exists(select 1 from agent_metadata_publication_selection where resource_type=#{key.resourceType}
              and app_id=#{key.owner.appId} and tenant_id is not distinct from #{key.owner.tenantId,jdbcType=BIGINT}
              and resource_code=#{key.resourceCode} and parent_id=#{parentId} and author_absent)
            """)
    boolean authorAbsent(@Param("key") NativeInstallationJournal.Key key, @Param("parentId") Long parentId);
    @Select("""
            select selected_version_id from agent_metadata_publication_selection where resource_type=#{key.resourceType}
              and app_id=#{key.owner.appId} and tenant_id is not distinct from #{key.owner.tenantId,jdbcType=BIGINT}
              and resource_code=#{key.resourceCode} and parent_id=#{parentId}
            """)
    Long selected(@Param("key") NativeInstallationJournal.Key key, @Param("parentId") Long parentId);
    @Select("""
            select case #{key.resourceType}
              when 'AGENT_CAPABILITY' then exists(select 1 from agent_capability d where d.id=#{parentId}
                and d.app_id=#{key.owner.appId} and d.tenant_id is not distinct from #{key.owner.tenantId,jdbcType=BIGINT}
                and d.capability_code=#{key.resourceCode} and (#{versionId,jdbcType=BIGINT} is null
                  or exists(select 1 from agent_capability_version v where v.id=#{versionId,jdbcType=BIGINT}
                    and v.capability_id=d.id and v.app_id=d.app_id and v.tenant_id is not distinct from d.tenant_id and v.status='ACTIVE')))
              when 'AGENT_SKILL_RELEASE' then exists(select 1 from agent_skill_definition d where d.id=#{parentId}
                and d.app_id=#{key.owner.appId} and d.tenant_id is not distinct from #{key.owner.tenantId,jdbcType=BIGINT}
                and d.skill_code=#{key.resourceCode} and (#{versionId,jdbcType=BIGINT} is null
                  or exists(select 1 from agent_skill_release v where v.id=#{versionId,jdbcType=BIGINT}
                    and v.definition_id=d.id and v.app_id=d.app_id and v.tenant_id is not distinct from d.tenant_id and v.status='ACTIVE')))
              when 'AGENT_RELEASE' then exists(select 1 from agent_definition d where d.id=#{parentId}
                and d.app_id=#{key.owner.appId} and d.tenant_id is not distinct from #{key.owner.tenantId,jdbcType=BIGINT}
                and d.agent_code=#{key.resourceCode} and (#{versionId,jdbcType=BIGINT} is null
                  or exists(select 1 from agent_release v where v.id=#{versionId,jdbcType=BIGINT}
                    and v.definition_id=d.id and v.app_id=d.app_id and v.tenant_id is not distinct from d.tenant_id and v.status='ACTIVE')))
              else false end
            """)
    boolean actualSelection(@Param("key") NativeInstallationJournal.Key key, @Param("parentId") Long parentId,
            @Param("versionId") Long versionId);
    @Insert("""
            insert into agent_metadata_publication_selection(resource_type,app_id,tenant_id,resource_code,parent_id,
                selected_version_id,author_absent,revision,selected_by,selected_at,selection_execution_reference)
            values(#{key.resourceType},#{key.owner.appId},#{key.owner.tenantId,jdbcType=BIGINT},#{key.resourceCode},#{parentId},
                #{versionId,jdbcType=BIGINT},#{authorAbsent},0,#{actorId},#{occurredAt},null)
            on conflict(resource_type,app_id,tenant_id,resource_code) do update
                set selected_version_id=excluded.selected_version_id,author_absent=excluded.author_absent,
                    revision=agent_metadata_publication_selection.revision+1,selected_by=excluded.selected_by,
                    selected_at=excluded.selected_at,selection_execution_reference=null
                where agent_metadata_publication_selection.parent_id=excluded.parent_id
            """)
    int select(@Param("key") NativeInstallationJournal.Key key, @Param("parentId") Long parentId,
            @Param("versionId") Long versionId, @Param("authorAbsent") boolean authorAbsent,
            @Param("actorId") Long actorId, @Param("occurredAt") java.time.Instant occurredAt);
    @Insert("""
            insert into agent_metadata_installation_publication(installation_action_id,resource_type,app_id,tenant_id,resource_code,
                installation_id,plan_revision,material_digest,parent_id,native_version_id,disposition,previous_selected_version_id,
                previous_author_absent,version_digest)
            select a.id,#{key.resourceType},#{key.owner.appId},#{key.owner.tenantId,jdbcType=BIGINT},#{key.resourceCode},
                #{reference.installationId},#{reference.planRevision},#{reference.materialDigest},#{publication.parentId},#{publication.versionId},
                #{publication.disposition},#{publication.previousSelectedVersionId,jdbcType=BIGINT},#{publication.previousAuthorAbsent},#{publication.versionDigest}
            from metadata_native_installation_action a where a.id=#{publication.installationActionId} and a.action='INSTALL'
                and a.resource_type=#{key.resourceType} and a.owner_app_id=#{key.owner.appId}
                and a.owner_scope=#{key.owner.scope} and a.owner_tenant_id is not distinct from #{key.owner.tenantId,jdbcType=BIGINT}
                and a.resource_code=#{key.resourceCode} and a.installation_id=#{reference.installationId}
                and a.plan_revision=#{reference.planRevision} and a.material_digest=#{reference.materialDigest}
                and a.native_version_id=#{publication.versionId}
            """)
    int recordPublication(@Param("key") NativeInstallationJournal.Key key, @Param("reference") NativeInstallationReference reference,
            @Param("publication") AgentPublicationSelectionPort.Publication publication);
    @Select("""
            select exists(select 1 from metadata_native_installation_action a
              join agent_metadata_installation_publication p on p.resource_type=a.resource_type and p.app_id=a.owner_app_id
                and p.tenant_id is not distinct from a.owner_tenant_id and p.resource_code=a.resource_code
                and p.installation_id=a.installation_id and p.plan_revision=a.plan_revision and p.material_digest=a.material_digest
                and p.native_version_id=a.native_version_id
              where a.resource_type=#{key.resourceType} and a.owner_scope=#{key.owner.scope} and a.owner_app_id=#{key.owner.appId}
                and a.owner_tenant_id is not distinct from #{key.owner.tenantId,jdbcType=BIGINT} and a.resource_code=#{key.resourceCode}
                and a.installation_id=#{reference.installationId} and a.plan_revision=#{reference.planRevision}
                and a.material_digest=#{reference.materialDigest} and a.after_state_digest=#{stateDigest}
                and ((a.action='RESTORE' and p.disposition='CURRENT') or (a.action='WITHDRAW' and p.disposition='PINNED')))
            """)
    boolean qualifiesWithdrawalState(@Param("key") NativeInstallationJournal.Key key,
            @Param("reference") NativeInstallationReference reference, @Param("stateDigest") String stateDigest);
    @Select("""
            select parent_id,native_version_id,disposition,previous_selected_version_id,previous_author_absent,version_digest,installation_action_id
            from agent_metadata_installation_publication where resource_type=#{key.resourceType} and app_id=#{key.owner.appId}
              and tenant_id is not distinct from #{key.owner.tenantId,jdbcType=BIGINT} and resource_code=#{key.resourceCode}
              and installation_id=#{reference.installationId} and plan_revision=#{reference.planRevision}
              and material_digest=#{reference.materialDigest} and native_version_id=#{versionId}
            """)
    @org.apache.ibatis.annotations.ConstructorArgs({
            @org.apache.ibatis.annotations.Arg(column="parent_id",javaType=Long.class),
            @org.apache.ibatis.annotations.Arg(column="native_version_id",javaType=Long.class),
            @org.apache.ibatis.annotations.Arg(column="disposition",javaType=io.saasforge.agent.port.metadata.AgentPublicationDisposition.class),
            @org.apache.ibatis.annotations.Arg(column="previous_selected_version_id",javaType=Long.class),
            @org.apache.ibatis.annotations.Arg(column="previous_author_absent",javaType=boolean.class),
            @org.apache.ibatis.annotations.Arg(column="version_digest",javaType=String.class),
            @org.apache.ibatis.annotations.Arg(column="installation_action_id",javaType=long.class)
    })
    AgentPublicationSelectionPort.Publication publication(@Param("key") NativeInstallationJournal.Key key,
            @Param("reference") NativeInstallationReference reference,@Param("versionId") Long versionId);
}
