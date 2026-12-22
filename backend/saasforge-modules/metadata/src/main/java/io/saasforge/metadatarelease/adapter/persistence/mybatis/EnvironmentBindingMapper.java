package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

public interface EnvironmentBindingMapper {
    @Select("select operation_tenant_id from metadata_release_installation where app_id=#{appId} and id=#{installationId}")
    Long operationTenantId(@Param("appId") Long appId, @Param("installationId") Long installationId);


    @Select("""
            select distinct r.value->>'logicalKey' as logical_key, r.value->>'kind' as kind,
                   r.value->>'contractJson' as contract_json, r.value->>'contractDigest' as contract_digest
            from metadata_release_installation i
            join metadata_release_bundle b on b.app_id = i.app_id and b.id = i.bundle_id
            join metadata_release_artifact a on a.app_id = i.app_id and a.bundle_id = i.bundle_id
            cross join lateral jsonb_array_elements(a.environment_requirements_json) r(value)
            where i.app_id = #{appId} and i.id = #{installationId} and b.schema_version = 2
              and r.value->>'logicalKey' = #{logicalKey}
            order by logical_key, kind, contract_digest
            """)
    @ConstructorArgs({
            @Arg(column = "logical_key", javaType = String.class),
            @Arg(column = "kind", javaType = String.class),
            @Arg(column = "contract_json", javaType = String.class),
            @Arg(column = "contract_digest", javaType = String.class)
    })
    List<RequirementRow> selectRequirements(@Param("appId") Long appId,
            @Param("installationId") Long installationId, @Param("logicalKey") String logicalKey);

    record RequirementRow(String logicalKey, String kind, String contractJson, String contractDigest) { }

    @Select("""
            select distinct a.resource_type, a.metadata_scope, a.source_app_code, a.source_tenant_code,
                a.resource_code, a.environment_requirements_json::text as requirements_json
            from metadata_release_installation i
            join metadata_release_bundle b on b.app_id=i.app_id and b.id=i.bundle_id and b.schema_version=2
            join metadata_release_artifact a on a.app_id=i.app_id and a.bundle_id=i.bundle_id
            where i.app_id=#{appId} and i.id=#{installationId}
                and exists (select 1 from jsonb_array_elements(a.environment_requirements_json) r
                    where r->>'logicalKey'=#{logicalKey})
            order by a.resource_type, a.metadata_scope, a.source_app_code, a.source_tenant_code, a.resource_code
            """)
    @ConstructorArgs({
            @Arg(column="resource_type", javaType=String.class), @Arg(column="metadata_scope", javaType=String.class),
            @Arg(column="source_app_code", javaType=String.class), @Arg(column="source_tenant_code", javaType=String.class),
            @Arg(column="resource_code", javaType=String.class), @Arg(column="requirements_json", javaType=String.class)
    })
    List<RequirementOwnerRow> requirementOwners(@Param("appId") Long appId, @Param("installationId") Long installationId,
            @Param("logicalKey") String logicalKey);

    record RequirementOwnerRow(String resourceType, String metadataScope, String appCode, String tenantCode,
                               String resourceCode, String requirementsJson) { }

    @Select("""
            select i.id as installation_id, i.state, i.plan_revision, b.bundle_digest,
                   exists (
                       select 1 from metadata_release_step s
                       where s.app_id = i.app_id and s.installation_id = i.id
                         and s.state = 'SUCCEEDED'
                   ) as has_successful_steps
            from metadata_release_installation i
            join metadata_release_bundle b on b.app_id = i.app_id and b.id = i.bundle_id
            where i.app_id = #{appId} and i.id = #{installationId}
            for update of i
            """)
    @ConstructorArgs({
            @Arg(column = "installation_id", javaType = Long.class),
            @Arg(column = "state", javaType = String.class),
            @Arg(column = "has_successful_steps", javaType = boolean.class),
            @Arg(column = "plan_revision", javaType = long.class),
            @Arg(column = "bundle_digest", javaType = String.class)
    })
    InstallationRow lockInstallation(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId
    );

    @Select("""
            select r.id, r.revision_no, b.logical_key, r.value_json::text as value_json,
                   r.target_config_revision, r.target_evidence_digest, r.binding_digest
            from metadata_environment_binding b
            join metadata_environment_binding_revision r
              on r.app_id = b.app_id and r.id = b.current_revision_id
            where b.app_id = #{appId} and b.installation_id = #{installationId}
            order by b.logical_key
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "revision_no", javaType = long.class),
            @Arg(column = "logical_key", javaType = String.class),
            @Arg(column = "value_json", javaType = String.class),
            @Arg(column = "target_config_revision", javaType = String.class),
            @Arg(column = "target_evidence_digest", javaType = String.class),
            @Arg(column = "binding_digest", javaType = String.class)
    })
    List<BindingRow> selectCurrentBindings(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId
    );

    @Select("""
            select b.installation_id, i.state, r.id, r.revision_no, b.logical_key,
                   r.value_json::text as value_json, r.target_config_revision, r.target_evidence_digest, r.binding_digest
            from metadata_environment_binding_revision r
            join metadata_environment_binding b
              on b.app_id = r.app_id and b.id = r.binding_id
             and b.current_revision_id = r.id
            join metadata_release_installation i
              on i.app_id = b.app_id and i.id = b.installation_id
            where r.app_id = #{appId} and r.id = #{bindingRevisionId}
            """)
    @ConstructorArgs({
            @Arg(column = "installation_id", javaType = Long.class),
            @Arg(column = "state", javaType = String.class),
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "revision_no", javaType = long.class),
            @Arg(column = "logical_key", javaType = String.class),
            @Arg(column = "value_json", javaType = String.class),
            @Arg(column = "target_config_revision", javaType = String.class),
            @Arg(column = "target_evidence_digest", javaType = String.class),
            @Arg(column = "binding_digest", javaType = String.class)
    })
    CurrentBindingAccessRow selectCurrentBinding(
            @Param("appId") Long appId,
            @Param("bindingRevisionId") Long bindingRevisionId
    );

    @Insert("""
            insert into metadata_release_installation (
                id, app_id, bundle_id, operation_tenant_id, binding_set_digest, request_key, content_digest,
                state, plan_revision, plan_digest, requested_by_type, requested_by_id,
                request_execution_reference, executor_type, executor_id,
                executor_execution_reference, created_at, updated_at, version_no,
                supersedes_installation_id
            )
            select #{newId}, i.app_id, i.bundle_id, i.operation_tenant_id, #{bindingSetDigest},
                   left(i.request_key, 80) || ':binding:' || #{newId}, #{contentDigest},
                   'BINDING_REQUIRED', i.plan_revision, null,
                   #{actorType}, #{actorId}, #{executionReference}, null, null, null,
                   #{createdAt}, #{createdAt}, 0, i.id
            from metadata_release_installation i
            where i.app_id = #{appId} and i.id = #{sourceInstallationId} and i.operation_tenant_id = #{operationTenantId}
            """)
    int insertVariant(
            @Param("newId") Long newId,
            @Param("appId") Long appId,
            @Param("sourceInstallationId") Long sourceInstallationId,
            @Param("operationTenantId") Long operationTenantId,
            @Param("bindingSetDigest") String bindingSetDigest,
            @Param("contentDigest") String contentDigest,
            @Param("actorType") String actorType,
            @Param("actorId") Long actorId,
            @Param("executionReference") String executionReference,
            @Param("createdAt") Instant createdAt
    );

    @Insert("""
            insert into metadata_environment_binding (
                id, app_id, installation_id, logical_key, current_revision_id,
                version_no, created_by_type, created_by_id, created_execution_reference,
                updated_by_type, updated_by_id, updated_execution_reference, created_at, updated_at
            ) values (
                #{id}, #{appId}, #{installationId}, #{logicalKey}, null,
                #{versionNo}, #{actorType}, #{actorId}, #{executionReference},
                #{actorType}, #{actorId}, #{executionReference}, #{createdAt}, #{createdAt}
            )
            """)
    int insertBinding(
            @Param("id") Long id,
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("logicalKey") String logicalKey,
            @Param("versionNo") long versionNo,
            @Param("actorType") String actorType,
            @Param("actorId") Long actorId,
            @Param("executionReference") String executionReference,
            @Param("createdAt") Instant createdAt
    );

    @Insert("""
            insert into metadata_environment_binding_revision (
                id, app_id, binding_id, revision_no, value_json,
                target_config_revision, target_evidence_digest, binding_digest, created_by_type, created_by_id,
                execution_reference, created_at
            ) values (
                #{id}, #{appId}, #{bindingId}, #{revisionNo}, cast(#{valueJson} as jsonb),
                #{targetConfigRevision}, #{targetEvidenceDigest}, #{bindingDigest}, #{actorType}, #{actorId},
                #{executionReference}, #{createdAt}
            )
            """)
    int insertRevision(
            @Param("id") Long id,
            @Param("appId") Long appId,
            @Param("bindingId") Long bindingId,
            @Param("revisionNo") long revisionNo,
            @Param("valueJson") String valueJson,
            @Param("targetConfigRevision") String targetConfigRevision,
            @Param("targetEvidenceDigest") String targetEvidenceDigest,
            @Param("bindingDigest") String bindingDigest,
            @Param("actorType") String actorType,
            @Param("actorId") Long actorId,
            @Param("executionReference") String executionReference,
            @Param("createdAt") Instant createdAt
    );

    @Select("""
            select id, version_no
            from metadata_environment_binding
            where app_id = #{appId} and installation_id = #{installationId}
              and logical_key = #{logicalKey}
            for update
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "version_no", javaType = long.class)
    })
    BindingAggregateRow lockBinding(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("logicalKey") String logicalKey
    );

    @Update("""
            update metadata_environment_binding
            set current_revision_id = #{revisionId}, version_no = #{newRevision}, updated_at = #{updatedAt},
                updated_by_type = #{actorType}, updated_by_id = #{actorId}, updated_execution_reference = #{executionReference}
            where app_id = #{appId} and id = #{bindingId} and version_no = #{expectedRevision}
            """)
    int updateCurrentRevision(
            @Param("appId") Long appId,
            @Param("bindingId") Long bindingId,
            @Param("revisionId") Long revisionId,
            @Param("expectedRevision") long expectedRevision,
            @Param("newRevision") long newRevision,
            @Param("actorType") String actorType,
            @Param("actorId") Long actorId,
            @Param("executionReference") String executionReference,
            @Param("updatedAt") Instant updatedAt
    );

    @Update("""
            update metadata_release_installation
            set binding_set_digest = #{bindingSetDigest}, content_digest = #{contentDigest},
                state = 'BINDING_REQUIRED', plan_revision = plan_revision + 1,
                plan_digest = null, updated_at = #{updatedAt}, version_no = version_no + 1
            where app_id = #{appId} and id = #{installationId}
              and state not in ('INSTALLING', 'READY')
            """)
    int invalidateInstallation(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("bindingSetDigest") String bindingSetDigest,
            @Param("contentDigest") String contentDigest,
            @Param("updatedAt") Instant updatedAt
    );

    record InstallationRow(
            Long installationId,
            String state,
            boolean hasSuccessfulSteps,
            long planRevision,
            String bundleDigest
    ) {
    }

    record BindingRow(
            Long id,
            long revisionNo,
            String logicalKey,
            String valueJson,
            String targetConfigRevision,
            String targetEvidenceDigest,
            String bindingDigest
    ) {
    }

    record BindingAggregateRow(Long id, long versionNo) {
    }

    record CurrentBindingAccessRow(
            Long installationId,
            String installationState,
            Long id,
            long revisionNo,
            String logicalKey,
            String valueJson,
            String targetConfigRevision,
            String targetEvidenceDigest,
            String bindingDigest
    ) {
    }
}
