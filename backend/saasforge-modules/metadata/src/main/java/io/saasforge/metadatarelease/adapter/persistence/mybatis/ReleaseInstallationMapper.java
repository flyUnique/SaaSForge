package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Mapper
public interface ReleaseInstallationMapper {

    @Update("""
            update metadata_release_installation
            set state = 'INSTALLING', executor_type = 'SYSTEM', executor_id = null,
                executor_execution_reference = #{executionReference},
                updated_at = #{updatedAt}, version_no = version_no + 1
            where app_id = #{appId} and id = #{installationId}
              and state = 'READY_TO_INSTALL'
            """)
    int markInstalling(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("executionReference") String executionReference,
            @Param("updatedAt") Instant updatedAt
    );

    @Select("""
            select id, app_id, bundle_id, state, plan_revision, plan_digest,
                   binding_set_digest, content_digest, version_no, operation_tenant_id
            from metadata_release_installation
            where app_id = #{appId} and id = #{installationId}
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "app_id", javaType = Long.class),
            @Arg(column = "bundle_id", javaType = Long.class),
            @Arg(column = "state", javaType = String.class),
            @Arg(column = "plan_revision", javaType = long.class),
            @Arg(column = "plan_digest", javaType = String.class),
            @Arg(column = "binding_set_digest", javaType = String.class),
            @Arg(column = "content_digest", javaType = String.class),
            @Arg(column = "version_no", javaType = long.class),
            @Arg(column = "operation_tenant_id", javaType = Long.class)
    })
    InstallationRow findInstallation(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId
    );

    @Select("""
            select exists(select 1 from metadata_release_application
                where app_id=#{appId} and installation_id=#{installationId} and operation='APPLY')
            """)
    boolean hasFormalApplication(@Param("appId") Long appId, @Param("installationId") Long installationId);

    @Select("""
            <script>
            select i.id as installation_id,coalesce(b.payload_json->'roots','[]'::jsonb)::text as roots_json,
                case when application.operation='APPLY' then 'FORMAL_APPLIED'
                    when application.operation='REVERT' then 'FORMAL_REVERTED'
                    when i.state&lt;&gt;'READY' then 'NOT_INSTALLED'
                    when not #{routeReadable} then 'INSTALLED'
                    when active.versions_json is not null and exists(select 1 from jsonb_array_elements(active.versions_json) v
                        where v->'reference'->'preparation'->>'installationId'=i.id::text)
                        then case when p.paused then 'PAUSED' else 'ROUTE_ACTIVE' end
                    when current.versions_json is not null and exists(select 1 from jsonb_array_elements(current.versions_json) v
                        where v->'reference'->'preparation'->>'installationId'=i.id::text) then 'PENDING_ACTIVATION'
                    when p.id is not null then 'SUPERSEDED'
                    else 'PENDING_APPLICATION' end as publication_status,
                (current.action='SAVE' and active.revision is not null and current.revision&gt;active.revision) is true as pending_revision
            from metadata_release_installation i join metadata_release_bundle b on b.app_id=i.app_id and b.id=i.bundle_id
            left join lateral (
                select policy.* from metadata_version_route_policy policy
                where policy.environment_code=#{environmentCode} and exists (
                    select 1 from jsonb_array_elements(b.payload_json->'roots') root
                    where policy.resource_type=root->'key'->>'resourceType' and policy.resource_key=root->'key'->>'resourceCode'
                        and policy.metadata_scope=root->'key'->>'metadataScope'
                        and (policy.metadata_scope='GLOBAL' or policy.app_id=i.app_id)
                        and (policy.metadata_scope&lt;&gt;'TENANT' or policy.owner_tenant_id=i.operation_tenant_id))
                order by policy.id limit 1
            ) p on true
            left join metadata_version_route_revision active on active.policy_id=p.id and active.revision=p.active_revision
            left join metadata_version_route_revision current on current.policy_id=p.id and current.revision=p.current_revision
            left join lateral (select operation from metadata_release_application a where a.app_id=i.app_id and a.installation_id=i.id
                order by a.applied_at desc,a.id desc limit 1) application on true
            where i.app_id=#{appId} and i.id in <foreach collection="installationIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "installation_id", javaType = Long.class),
            @Arg(column = "roots_json", javaType = String.class),
            @Arg(column = "publication_status", javaType = String.class),
            @Arg(column = "pending_revision", javaType = boolean.class)
    })
    List<PublicationSummaryRow> findPublicationSummaries(
            @Param("appId") Long appId, @Param("installationIds") List<Long> installationIds,
            @Param("environmentCode") String environmentCode, @Param("routeReadable") boolean routeReadable);

    record PublicationSummaryRow(Long installationId, String rootsJson, String publicationStatus, boolean pendingRevision) {
    }

    @Select("""
            select id, app_id, bundle_id, state, plan_revision, plan_digest,
                   binding_set_digest, content_digest, version_no, operation_tenant_id
            from metadata_release_installation
            where app_id = #{appId} and operation_tenant_id = #{operationTenantId}
            order by created_at desc, id desc
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "app_id", javaType = Long.class),
            @Arg(column = "bundle_id", javaType = Long.class),
            @Arg(column = "state", javaType = String.class),
            @Arg(column = "plan_revision", javaType = long.class),
            @Arg(column = "plan_digest", javaType = String.class),
            @Arg(column = "binding_set_digest", javaType = String.class),
            @Arg(column = "content_digest", javaType = String.class),
            @Arg(column = "version_no", javaType = long.class),
            @Arg(column = "operation_tenant_id", javaType = Long.class)
    })
    List<InstallationRow> findInstallations(@Param("appId") Long appId, @Param("operationTenantId") Long operationTenantId);

    @Select("select count(*) from metadata_release_installation where app_id = #{appId} and operation_tenant_id = #{operationTenantId}")
    long countInstallations(@Param("appId") Long appId, @Param("operationTenantId") Long operationTenantId);

    @Select("""
            select id, app_id, bundle_id, state, plan_revision, plan_digest,
                   binding_set_digest, content_digest, version_no, operation_tenant_id
            from metadata_release_installation
            where app_id = #{appId} and operation_tenant_id = #{operationTenantId}
            order by id desc
            limit #{limit} offset #{offset}
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "app_id", javaType = Long.class),
            @Arg(column = "bundle_id", javaType = Long.class),
            @Arg(column = "state", javaType = String.class),
            @Arg(column = "plan_revision", javaType = long.class),
            @Arg(column = "plan_digest", javaType = String.class),
            @Arg(column = "binding_set_digest", javaType = String.class),
            @Arg(column = "content_digest", javaType = String.class),
            @Arg(column = "version_no", javaType = long.class),
            @Arg(column = "operation_tenant_id", javaType = Long.class)
    })
    List<InstallationRow> findInstallationPage(
            @Param("appId") Long appId,
            @Param("operationTenantId") Long operationTenantId,
            @Param("offset") long offset,
            @Param("limit") int limit
    );

    @Select("""
            select schema_version, origin_bundle_key, bundle_digest,
                   payload_json::text as payload_json
            from metadata_release_bundle
            where app_id = #{appId} and id = #{bundleId}
            """)
    @ConstructorArgs({
            @Arg(column = "schema_version", javaType = int.class),
            @Arg(column = "origin_bundle_key", javaType = String.class),
            @Arg(column = "bundle_digest", javaType = String.class),
            @Arg(column = "payload_json", javaType = String.class)
    })
    BundleRow findBundle(@Param("appId") Long appId, @Param("bundleId") Long bundleId);

    @Select("""
            select id, resource_type, metadata_scope, source_app_code, source_tenant_code, resource_code,
                   origin_domain, source_version, portable_digest, schema_version,
                   payload_json::text as payload_json,
                   environment_requirements_json::text as environment_requirements_json,
                   capabilities_json::text as capabilities_json,
                   attachments_json::text as attachments_json
            from metadata_release_artifact
            where app_id = #{appId} and bundle_id = #{bundleId}
            order by id
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "resource_type", javaType = String.class),
            @Arg(column = "metadata_scope", javaType = String.class),
            @Arg(column = "source_app_code", javaType = String.class),
            @Arg(column = "source_tenant_code", javaType = String.class),
            @Arg(column = "resource_code", javaType = String.class),
            @Arg(column = "origin_domain", javaType = String.class),
            @Arg(column = "source_version", javaType = String.class),
            @Arg(column = "portable_digest", javaType = String.class),
            @Arg(column = "schema_version", javaType = int.class),
            @Arg(column = "payload_json", javaType = String.class),
            @Arg(column = "environment_requirements_json", javaType = String.class),
            @Arg(column = "capabilities_json", javaType = String.class),
            @Arg(column = "attachments_json", javaType = String.class)
    })
    List<ArtifactRow> findArtifacts(
            @Param("appId") Long appId,
            @Param("bundleId") Long bundleId
    );

    @Select("""
            select consumer_artifact_id, dependency_artifact_id
            from metadata_release_dependency
            where app_id = #{appId} and bundle_id = #{bundleId}
            order by consumer_artifact_id, dependency_artifact_id
            """)
    @ConstructorArgs({
            @Arg(column = "consumer_artifact_id", javaType = Long.class),
            @Arg(column = "dependency_artifact_id", javaType = Long.class)
    })
    List<DependencyRow> findDependencies(
            @Param("appId") Long appId,
            @Param("bundleId") Long bundleId
    );

    @Select("""
            select plan_revision, plan_digest, bundle_digest, binding_set_digest,
                   capability_digest, source_mapping_digest, target_baseline_digest,
                   topology_digest, evidence_digests_json::text as evidence_digests_json,
                   validation_report_json::text as validation_report_json
            from metadata_release_preflight_snapshot
            where app_id = #{appId} and installation_id = #{installationId}
              and plan_revision = #{planRevision}
            """)
    @ConstructorArgs({
            @Arg(column = "plan_revision", javaType = long.class),
            @Arg(column = "plan_digest", javaType = String.class),
            @Arg(column = "bundle_digest", javaType = String.class),
            @Arg(column = "binding_set_digest", javaType = String.class),
            @Arg(column = "capability_digest", javaType = String.class),
            @Arg(column = "source_mapping_digest", javaType = String.class),
            @Arg(column = "target_baseline_digest", javaType = String.class),
            @Arg(column = "topology_digest", javaType = String.class),
            @Arg(column = "evidence_digests_json", javaType = String.class),
            @Arg(column = "validation_report_json", javaType = String.class)
    })
    PreflightRow findPreflight(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("planRevision") long planRevision
    );

    @Insert("""
            insert into metadata_release_preflight_snapshot (
                id, app_id, installation_id, plan_revision, plan_digest, bundle_digest,
                binding_set_digest, capability_digest, source_mapping_digest,
                target_baseline_digest, topology_digest, evidence_digests_json,
                validation_report_json, created_by_type, created_by_id,
                execution_reference, created_at
            ) values (
                #{id}, #{appId}, #{installationId}, #{planRevision}, #{planDigest},
                #{bundleDigest}, #{bindingSetDigest}, #{capabilityDigest},
                #{sourceMappingDigest}, #{targetBaselineDigest}, #{topologyDigest},
                cast(#{evidenceDigestsJson} as jsonb), cast(#{validationReportJson} as jsonb),
                #{actorType}, #{actorId}, #{executionReference}, #{createdAt}
            )
            """)
    int insertPreflight(
            @Param("id") Long id,
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("planRevision") long planRevision,
            @Param("planDigest") String planDigest,
            @Param("bundleDigest") String bundleDigest,
            @Param("bindingSetDigest") String bindingSetDigest,
            @Param("capabilityDigest") String capabilityDigest,
            @Param("sourceMappingDigest") String sourceMappingDigest,
            @Param("targetBaselineDigest") String targetBaselineDigest,
            @Param("topologyDigest") String topologyDigest,
            @Param("evidenceDigestsJson") String evidenceDigestsJson,
            @Param("validationReportJson") String validationReportJson,
            @Param("actorType") String actorType,
            @Param("actorId") Long actorId,
            @Param("executionReference") String executionReference,
            @Param("createdAt") Instant createdAt
    );

    @Update("""
            update metadata_release_installation
            set state = #{state}, plan_revision = #{planRevision},
                plan_digest = #{planDigest}, updated_at = #{updatedAt},
                version_no = version_no + 1
            where app_id = #{appId} and id = #{installationId}
              and version_no = #{expectedVersion}
              and state not in ('INSTALLING', 'READY')
              and not exists (
                  select 1 from metadata_release_step s
                  where s.app_id = #{appId} and s.installation_id = #{installationId}
                    and s.state = 'SUCCEEDED'
              )
            """)
    int updatePreflight(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("expectedVersion") long expectedVersion,
            @Param("state") String state,
            @Param("planRevision") long planRevision,
            @Param("planDigest") String planDigest,
            @Param("updatedAt") Instant updatedAt
    );

    @Delete("""
            delete from metadata_release_step
            where app_id = #{appId} and installation_id = #{installationId}
              and state <> 'SUCCEEDED'
            """)
    int deleteUnfinishedSteps(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId
    );

    @Insert("""
            insert into metadata_release_step (
                id, app_id, installation_id, resource_type, resource_key,
                state, attempt_count, version_no
            ) values (
                #{id}, #{appId}, #{installationId}, #{resourceType}, #{resourceKey},
                'PENDING', 0, 0
            )
            """)
    int insertStep(
            @Param("id") Long id,
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("resourceType") String resourceType,
            @Param("resourceKey") String resourceKey
    );

    @Select("""
            select id, resource_type, resource_key, version_no
            from metadata_release_step
            where app_id = #{appId} and installation_id = #{installationId}
              and state in ('PENDING','FAILED','RUNNING')
            order by resource_type, resource_key
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "resource_type", javaType = String.class),
            @Arg(column = "resource_key", javaType = String.class),
            @Arg(column = "version_no", javaType = long.class)
    })
    List<StepRow> findUnfinishedSteps(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId
    );

    @Update("""
            update metadata_release_step
            set state = 'RUNNING',
                job_id = #{jobId},
                native_job_attempt = #{jobAttempt},
                attempt_count = attempt_count + 1,
                started_at = #{startedAt},
                finished_at = null,
                error_code = null,
                error_message = null,
                version_no = version_no + 1
            where app_id = #{appId}
              and installation_id = #{installationId}
              and resource_key = #{resourceKey}
              and (state in ('PENDING','FAILED') or (state = 'RUNNING' and (job_id != #{jobId} or native_job_attempt < #{jobAttempt})))
              and version_no = #{expectedRevision}
              and exists (select 1 from metadata_release_installation i where i.id = #{installationId}
                  and i.app_id = #{appId} and i.operation_tenant_id = #{operationTenantId} and i.plan_revision = #{planRevision})
            """)
    int claimStep(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("resourceKey") String resourceKey,
            @Param("expectedRevision") long expectedRevision,
            @Param("jobId") Long jobId,
            @Param("startedAt") Instant startedAt,
            @Param("operationTenantId") Long operationTenantId,
            @Param("planRevision") long planRevision,
            @Param("jobAttempt") int jobAttempt
    );

    @Select("""
            select count(*)
            from metadata_release_installation
            where app_id = #{appId}
              and id = #{installationId}
              and plan_revision = #{planRevision}
            """)
    int countInstallation(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("planRevision") long planRevision
    );

    @Insert("""
            insert into metadata_release_resource_mapping (
                id, app_id, portable_identity, resource_type, metadata_scope,
                source_app_code, source_tenant_code, resource_code, origin_domain, source_version,
                portable_digest, materialization_digest, local_resource_id,
                local_version_id, installed_digest, installed_at, execution_reference, material_id, prepared_reference_json, reference_schema_version
            ) values (
                #{id}, #{appId}, #{portableIdentity}, #{resourceType}, #{metadataScope},
                #{sourceAppCode}, #{sourceTenantCode}, #{resourceCode}, #{originDomain}, #{sourceVersion},
                #{portableDigest}, #{materializationDigest}, #{localResourceId},
                #{localVersionId}, #{installedDigest}, #{installedAt}, #{executionReference}, #{materialId}, cast(#{preparedReferenceJson} as jsonb), 2
            )
            on conflict (app_id, portable_identity, materialization_digest) do nothing
            """)
    int insertMapping(
            @Param("id") Long id,
            @Param("appId") Long appId,
            @Param("portableIdentity") String portableIdentity,
            @Param("resourceType") String resourceType,
            @Param("metadataScope") String metadataScope,
            @Param("sourceAppCode") String sourceAppCode,
            @Param("sourceTenantCode") String sourceTenantCode,
            @Param("resourceCode") String resourceCode,
            @Param("originDomain") String originDomain,
            @Param("sourceVersion") String sourceVersion,
            @Param("portableDigest") String portableDigest,
            @Param("materializationDigest") String materializationDigest,
            @Param("localResourceId") Long localResourceId,
            @Param("localVersionId") Long localVersionId,
            @Param("installedDigest") String installedDigest,
            @Param("materialId") Long materialId,
            @Param("preparedReferenceJson") String preparedReferenceJson,
            @Param("installedAt") Instant installedAt,
            @Param("executionReference") String executionReference
    );

    @Select("""
            select id, app_id, portable_identity, resource_type, metadata_scope,
                   source_app_code, source_tenant_code, resource_code, origin_domain, source_version,
                   portable_digest, materialization_digest, local_resource_id,
                   local_version_id, installed_digest, prepared_reference_json::text as prepared_reference_json
            from metadata_release_resource_mapping
            where app_id = #{appId}
              and portable_identity = #{portableIdentity}
              and materialization_digest = #{materializationDigest}
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "app_id", javaType = Long.class),
            @Arg(column = "portable_identity", javaType = String.class),
            @Arg(column = "resource_type", javaType = String.class),
            @Arg(column = "metadata_scope", javaType = String.class),
            @Arg(column = "source_app_code", javaType = String.class),
            @Arg(column = "source_tenant_code", javaType = String.class),
            @Arg(column = "resource_code", javaType = String.class),
            @Arg(column = "origin_domain", javaType = String.class),
            @Arg(column = "source_version", javaType = String.class),
            @Arg(column = "portable_digest", javaType = String.class),
            @Arg(column = "materialization_digest", javaType = String.class),
            @Arg(column = "local_resource_id", javaType = Long.class),
            @Arg(column = "local_version_id", javaType = Long.class),
            @Arg(column = "installed_digest", javaType = String.class),
            @Arg(column = "prepared_reference_json", javaType = String.class)
    })
    Optional<MappingRow> findMapping(
            @Param("appId") Long appId,
            @Param("portableIdentity") String portableIdentity,
            @Param("materializationDigest") String materializationDigest
    );

    @Update("""
            update metadata_release_step
            set state = 'SUCCEEDED',
                mapping_id = #{mappingId},
                finished_at = #{finishedAt},
                version_no = version_no + 1
            where app_id = #{appId}
              and installation_id = #{installationId}
              and resource_type = #{resourceType}
              and resource_key = #{resourceKey}
              and state = 'RUNNING' and id = #{stepId} and version_no = #{stepRevision}
              and job_id = #{jobId} and native_job_attempt = #{jobAttempt}
              and exists(select 1 from metadata_release_installation i where i.id = #{installationId}
                  and i.app_id = #{appId} and i.operation_tenant_id = #{operationTenantId} and i.plan_revision = #{planRevision})
            """)
    int completeStep(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("resourceType") String resourceType,
            @Param("resourceKey") String resourceKey,
            @Param("mappingId") Long mappingId,
            @Param("finishedAt") Instant finishedAt,
            @Param("stepId") Long stepId, @Param("stepRevision") long stepRevision,
            @Param("jobId") Long jobId, @Param("jobAttempt") int jobAttempt,
            @Param("operationTenantId") Long operationTenantId, @Param("planRevision") long planRevision
    );

    @Update("""
            update metadata_release_installation set state = #{state}, version_no = version_no + 1,
                updated_at = #{now}, executor_type = 'SYSTEM', executor_id = null, executor_execution_reference = #{executionReference}
            where app_id = #{appId} and id = #{installationId} and operation_tenant_id = #{operationTenantId}
              and plan_revision = #{planRevision} and state in ('INSTALLING','CHECK_REQUIRED','APPROVAL_REQUIRED','PREVIEW_REQUIRED')
            """)
    int updatePreparationState(@Param("appId") Long appId, @Param("operationTenantId") Long operationTenantId,
            @Param("installationId") Long installationId, @Param("planRevision") long planRevision,
            @Param("state") String state, @Param("executionReference") String executionReference, @Param("now") Instant now);

    @Select("""
            select m.id, m.app_id, m.portable_identity, m.resource_type, m.metadata_scope,
                   m.source_app_code, m.source_tenant_code, m.resource_code, m.origin_domain, m.source_version,
                   m.portable_digest, m.materialization_digest, m.local_resource_id,
                   m.local_version_id, m.installed_digest, m.prepared_reference_json::text as prepared_reference_json
            from metadata_release_step s
            join metadata_release_resource_mapping m
              on m.app_id = s.app_id and m.id = s.mapping_id
            where s.app_id = #{appId}
              and s.installation_id = #{installationId}
              and s.resource_type = #{resourceType}
              and s.resource_key = #{resourceKey}
              and s.state = 'SUCCEEDED'
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "app_id", javaType = Long.class),
            @Arg(column = "portable_identity", javaType = String.class),
            @Arg(column = "resource_type", javaType = String.class),
            @Arg(column = "metadata_scope", javaType = String.class),
            @Arg(column = "source_app_code", javaType = String.class),
            @Arg(column = "source_tenant_code", javaType = String.class),
            @Arg(column = "resource_code", javaType = String.class),
            @Arg(column = "origin_domain", javaType = String.class),
            @Arg(column = "source_version", javaType = String.class),
            @Arg(column = "portable_digest", javaType = String.class),
            @Arg(column = "materialization_digest", javaType = String.class),
            @Arg(column = "local_resource_id", javaType = Long.class),
            @Arg(column = "local_version_id", javaType = Long.class),
            @Arg(column = "installed_digest", javaType = String.class),
            @Arg(column = "prepared_reference_json", javaType = String.class)
    })
    Optional<MappingRow> findInstalled(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("resourceType") String resourceType,
            @Param("resourceKey") String resourceKey
    );

    @Select("""
            select m.id, m.app_id, m.portable_identity, m.resource_type, m.metadata_scope,
                   m.source_app_code, m.source_tenant_code, m.resource_code, m.origin_domain, m.source_version,
                   m.portable_digest, m.materialization_digest, m.local_resource_id,
                   m.local_version_id, m.installed_digest, m.prepared_reference_json::text as prepared_reference_json
            from metadata_release_step s
            join metadata_release_resource_mapping m
              on m.app_id = s.app_id and m.id = s.mapping_id
            where s.app_id = #{appId} and s.installation_id = #{installationId}
              and s.state = 'SUCCEEDED'
            order by s.resource_type, s.resource_key
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "app_id", javaType = Long.class),
            @Arg(column = "portable_identity", javaType = String.class),
            @Arg(column = "resource_type", javaType = String.class),
            @Arg(column = "metadata_scope", javaType = String.class),
            @Arg(column = "source_app_code", javaType = String.class),
            @Arg(column = "source_tenant_code", javaType = String.class),
            @Arg(column = "resource_code", javaType = String.class),
            @Arg(column = "origin_domain", javaType = String.class),
            @Arg(column = "source_version", javaType = String.class),
            @Arg(column = "portable_digest", javaType = String.class),
            @Arg(column = "materialization_digest", javaType = String.class),
            @Arg(column = "local_resource_id", javaType = Long.class),
            @Arg(column = "local_version_id", javaType = Long.class),
            @Arg(column = "installed_digest", javaType = String.class),
            @Arg(column = "prepared_reference_json", javaType = String.class)
    })
    List<MappingRow> findInstalledForInstallation(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId
    );

    @Update("""
            update metadata_release_step
            set state = 'FAILED', finished_at = #{finishedAt}, error_code = #{errorCode},
                error_message = #{errorMessage}, version_no = version_no + 1
            where app_id = #{appId} and installation_id = #{installationId}
              and resource_type = #{resourceType} and resource_key = #{resourceKey}
              and state = 'RUNNING' and job_id = #{jobId}
              and id = #{stepId} and version_no = #{stepRevision} and native_job_attempt = #{jobAttempt}
              and exists (select 1 from metadata_release_installation i where i.app_id = #{appId}
                  and i.id = #{installationId} and i.operation_tenant_id = #{operationTenantId} and i.plan_revision = #{planRevision})
            """)
    int failStep(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("resourceType") String resourceType,
            @Param("resourceKey") String resourceKey,
            @Param("jobId") Long jobId,
            @Param("stepId") Long stepId,
            @Param("stepRevision") long stepRevision,
            @Param("jobAttempt") int jobAttempt,
            @Param("operationTenantId") Long operationTenantId,
            @Param("planRevision") long planRevision,
            @Param("errorCode") String errorCode,
            @Param("errorMessage") String errorMessage,
            @Param("finishedAt") Instant finishedAt
    );

    @Select("""
            select count(*)
            from metadata_release_step
            where app_id = #{appId} and installation_id = #{installationId}
              and state <> 'SUCCEEDED'
            """)
    int countUnfinishedSteps(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId
    );

    @Insert("""
            insert into metadata_release_set (
                id, app_id, installation_id, release_domain, set_digest, state,
                created_by_type, created_by_id, execution_reference, created_at
            ) values (
                #{id}, #{appId}, #{installationId}, #{releaseDomain}, #{setDigest}, 'READY',
                #{actorType}, #{actorId}, #{executionReference}, #{createdAt}
            )
            on conflict (app_id, installation_id) do nothing
            """)
    int insertReleaseSet(
            @Param("id") Long id,
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("releaseDomain") String releaseDomain,
            @Param("setDigest") String setDigest,
            @Param("actorType") String actorType,
            @Param("actorId") Long actorId,
            @Param("executionReference") String executionReference,
            @Param("createdAt") Instant createdAt
    );

    @Select("""
            select id, set_digest, state
            from metadata_release_set
            where app_id = #{appId} and installation_id = #{installationId}
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "set_digest", javaType = String.class),
            @Arg(column = "state", javaType = String.class)
    })
    ReleaseSetRow findReleaseSet(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId
    );

    @Select("""
            select id, installation_id as installationId, release_domain as releaseDomain
            from metadata_release_set
            where app_id = #{appId} and installation_id = #{installationId}
              and state = 'READY'
            """)
    ReadySetRow findReadySet(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId
    );

    @Insert("""
            insert into metadata_release_set_member (
                id, app_id, release_set_id, mapping_id, resource_type,
                portable_identity, portable_digest, local_resource_id,
                local_version_id, installed_digest, created_at
            )
            select #{id}, m.app_id, #{releaseSetId}, m.id, m.resource_type,
                   m.portable_identity, m.portable_digest, m.local_resource_id,
                   m.local_version_id, m.installed_digest, #{createdAt}
            from metadata_release_step s
            join metadata_release_resource_mapping m
              on m.app_id = s.app_id and m.id = s.mapping_id
            where s.app_id = #{appId} and s.installation_id = #{installationId}
              and s.resource_type = #{resourceType} and s.resource_key = #{resourceKey}
              and s.state = 'SUCCEEDED'
            on conflict (app_id, release_set_id, resource_type, portable_identity) do nothing
            """)
    int insertReleaseSetMember(
            @Param("id") Long id,
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("releaseSetId") Long releaseSetId,
            @Param("resourceType") String resourceType,
            @Param("resourceKey") String resourceKey,
            @Param("createdAt") Instant createdAt
    );

    @Update("""
            update metadata_release_installation
            set state = 'READY', executor_type = #{actorType}, executor_id = #{actorId},
                executor_execution_reference = #{executionReference},
                updated_at = #{updatedAt}, version_no = version_no + 1
            where app_id = #{appId} and id = #{installationId}
              and plan_revision = #{planRevision} and state in ('READY_TO_INSTALL','INSTALLING','CHECK_REQUIRED','APPROVAL_REQUIRED','PREVIEW_REQUIRED')
            """)
    int markReady(
            @Param("appId") Long appId,
            @Param("installationId") Long installationId,
            @Param("planRevision") long planRevision,
            @Param("actorType") String actorType,
            @Param("actorId") Long actorId,
            @Param("executionReference") String executionReference,
            @Param("updatedAt") Instant updatedAt
    );

    @Select("""
            select i.id as installation_id, i.operation_tenant_id, b.schema_version as bundle_schema_version,
                   m.reference_schema_version, i.state, m.resource_type, m.local_version_id,
                   (rs.id is not null and rs.state = 'READY') as release_set_ready,
                   true as resource_available
            from metadata_release_installation i
            join metadata_release_bundle b on b.app_id = i.app_id and b.id = i.bundle_id
            join metadata_release_step s
              on s.app_id = i.app_id and s.installation_id = i.id and s.state = 'SUCCEEDED'
            join metadata_release_resource_mapping m
              on m.app_id = s.app_id and m.id = s.mapping_id
            left join metadata_release_set rs
              on rs.app_id = i.app_id and rs.installation_id = i.id
            where i.app_id = #{appId}
              and i.id = #{bindingId}
              and m.resource_type = #{resourceType}
              and m.local_version_id = #{localVersionId}
            """)
    @ConstructorArgs({
            @Arg(column = "installation_id", javaType = Long.class),
            @Arg(column = "operation_tenant_id", javaType = Long.class),
            @Arg(column = "bundle_schema_version", javaType = int.class),
            @Arg(column = "reference_schema_version", javaType = int.class),
            @Arg(column = "state", javaType = String.class),
            @Arg(column = "resource_type", javaType = String.class),
            @Arg(column = "local_version_id", javaType = Long.class),
            @Arg(column = "release_set_ready", javaType = boolean.class),
            @Arg(column = "resource_available", javaType = boolean.class)
    })
    Optional<AdmissionRow> findAdmission(
            @Param("appId") Long appId,
            @Param("bindingId") Long bindingId,
            @Param("resourceType") String resourceType,
            @Param("localVersionId") Long localVersionId
    );

    record MappingRow(
            Long id,
            Long appId,
            String portableIdentity,
            String resourceType,
            String metadataScope,
            String sourceAppCode,
            String sourceTenantCode,
            String resourceCode,
            String originDomain,
            String sourceVersion,
            String portableDigest,
            String materializationDigest,
            Long localResourceId,
            Long localVersionId,
            String installedDigest,
            String preparedReferenceJson
    ) {
    }

    record InstallationRow(
            Long id,
            Long appId,
            Long bundleId,
            String state,
            long planRevision,
            String planDigest,
            String bindingSetDigest,
            String contentDigest,
            long versionNo,
            Long operationTenantId
    ) {
    }

    record BundleRow(int schemaVersion, String originBundleKey, String bundleDigest, String payloadJson) {
    }

    record ArtifactRow(
            Long id,
            String resourceType,
            String metadataScope,
            String sourceAppCode,
            String sourceTenantCode,
            String resourceCode,
            String originDomain,
            String sourceVersion,
            String portableDigest,
            int schemaVersion,
            String payloadJson,
            String environmentRequirementsJson,
            String capabilitiesJson,
            String attachmentsJson
    ) {
    }

    record DependencyRow(Long consumerArtifactId, Long dependencyArtifactId) {
    }

    record PreflightRow(
            long planRevision,
            String planDigest,
            String bundleDigest,
            String bindingSetDigest,
            String capabilityDigest,
            String sourceMappingDigest,
            String targetBaselineDigest,
            String topologyDigest,
            String evidenceDigestsJson,
            String validationReportJson
    ) {
    }

    record StepRow(Long id, String resourceType, String resourceKey, long versionNo) {
    }

    record ReleaseSetRow(Long id, String setDigest, String state) {
    }

    record ReadySetRow(Long id, Long installationId, String releaseDomain) {
    }

    record AdmissionRow(
            Long installationId,
            Long operationTenantId,
            int bundleSchemaVersion,
            int referenceSchemaVersion,
            String state,
            String resourceType,
            Long localVersionId,
            boolean releaseSetReady,
            boolean resourceAvailable
    ) {
    }
}
