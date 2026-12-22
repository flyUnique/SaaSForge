package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Mapper
public interface ReleasePromotionMapper {

    @Select("""
            select id, origin_bundle_key, bundle_digest
            from metadata_release_bundle
            where app_id = #{appId} and bundle_digest = #{bundleDigest}
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "origin_bundle_key", javaType = String.class),
            @Arg(column = "bundle_digest", javaType = String.class)
    })
    BundleIdentityRow findBundleByDigest(
            @Param("appId") Long appId,
            @Param("bundleDigest") String bundleDigest
    );

    @Select("""
            select id, origin_bundle_key, bundle_digest
            from metadata_release_bundle
            where app_id = #{appId} and origin_bundle_key = #{originBundleKey}
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "origin_bundle_key", javaType = String.class),
            @Arg(column = "bundle_digest", javaType = String.class)
    })
    BundleIdentityRow findBundleByKey(
            @Param("appId") Long appId,
            @Param("originBundleKey") String originBundleKey
    );

    @Select("""
            select b.id, (b.payload_json->'roots')::text as roots_json,
                   b.bundle_digest, b.artifact_count, b.created_at,
                   (select count(*) from metadata_release_promotion p
                    where p.app_id = b.app_id and p.bundle_id = b.id) as push_count,
                   (select count(*) from metadata_release_promotion p
                    where p.app_id = b.app_id and p.bundle_id = b.id
                      and p.state in ('RECEIVED', 'READY')) as received_count
            from metadata_release_bundle b
            where b.app_id = #{appId}
              and b.origin_id is null
              and (cast(#{beforeId} as bigint) is null or b.id < #{beforeId})
            order by b.id desc
            limit #{limit}
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "roots_json", javaType = String.class),
            @Arg(column = "bundle_digest", javaType = String.class),
            @Arg(column = "artifact_count", javaType = int.class),
            @Arg(column = "created_at", javaType = Instant.class),
            @Arg(column = "push_count", javaType = long.class),
            @Arg(column = "received_count", javaType = long.class)
    })
    List<BundleHistoryRow> findBundleHistory(
            @Param("appId") Long appId,
            @Param("limit") int limit,
            @Param("beforeId") Long beforeId
    );

    @Insert("""
            insert into metadata_release_bundle (
                id, app_id, origin_id, schema_version, origin_bundle_key, bundle_digest,
                root_count, artifact_count, payload_json, source_actor_type,
                source_actor_id, source_execution_reference, created_at
            ) values (
                #{id}, #{appId}, #{originId}, #{schemaVersion}, #{originBundleKey},
                #{bundleDigest}, #{rootCount}, #{artifactCount}, cast(#{payloadJson} as jsonb),
                #{actorType}, #{actorId}, #{executionReference}, #{createdAt}
            )
            on conflict do nothing
            """)
    int insertBundle(
            @Param("id") Long id,
            @Param("appId") Long appId,
            @Param("originId") Long originId,
            @Param("schemaVersion") int schemaVersion,
            @Param("originBundleKey") String originBundleKey,
            @Param("bundleDigest") String bundleDigest,
            @Param("rootCount") int rootCount,
            @Param("artifactCount") int artifactCount,
            @Param("payloadJson") String payloadJson,
            @Param("actorType") String actorType,
            @Param("actorId") Long actorId,
            @Param("executionReference") String executionReference,
            @Param("createdAt") Instant createdAt
    );

    @Insert("""
            insert into metadata_release_artifact (
                id, app_id, bundle_id, resource_type, metadata_scope, source_app_code, source_tenant_code,
                resource_code, origin_domain, source_version, portable_digest,
                schema_version, payload_json, environment_requirements_json,
                capabilities_json, attachments_json, created_at
            ) values (
                #{id}, #{appId}, #{bundleId}, #{resourceType}, #{metadataScope},
                #{sourceAppCode}, #{sourceTenantCode}, #{resourceCode}, #{originDomain}, #{sourceVersion},
                #{portableDigest}, #{schemaVersion}, cast(#{payloadJson} as jsonb),
                cast(#{environmentRequirementsJson} as jsonb),
                cast(#{capabilitiesJson} as jsonb), cast(#{attachmentsJson} as jsonb), #{createdAt}
            )
            """)
    int insertArtifact(
            @Param("id") Long id,
            @Param("appId") Long appId,
            @Param("bundleId") Long bundleId,
            @Param("resourceType") String resourceType,
            @Param("metadataScope") String metadataScope,
            @Param("sourceAppCode") String sourceAppCode,
            @Param("sourceTenantCode") String sourceTenantCode,
            @Param("resourceCode") String resourceCode,
            @Param("originDomain") String originDomain,
            @Param("sourceVersion") String sourceVersion,
            @Param("portableDigest") String portableDigest,
            @Param("schemaVersion") int schemaVersion,
            @Param("payloadJson") String payloadJson,
            @Param("environmentRequirementsJson") String environmentRequirementsJson,
            @Param("capabilitiesJson") String capabilitiesJson,
            @Param("attachmentsJson") String attachmentsJson,
            @Param("createdAt") Instant createdAt
    );

    @Insert("""
            insert into metadata_release_dependency (
                id, app_id, bundle_id, consumer_artifact_id, dependency_artifact_id,
                dependency_resource_type, dependency_scope, dependency_app_code, dependency_tenant_code,
                dependency_resource_code, dependency_origin_domain,
                dependency_source_version, dependency_portable_digest, created_at
            ) values (
                #{id}, #{appId}, #{bundleId}, #{consumerArtifactId}, #{dependencyArtifactId},
                #{resourceType}, #{metadataScope}, #{sourceAppCode}, #{sourceTenantCode}, #{resourceCode},
                #{originDomain}, #{sourceVersion}, #{portableDigest}, #{createdAt}
            )
            """)
    int insertDependency(
            @Param("id") Long id,
            @Param("appId") Long appId,
            @Param("bundleId") Long bundleId,
            @Param("consumerArtifactId") Long consumerArtifactId,
            @Param("dependencyArtifactId") Long dependencyArtifactId,
            @Param("resourceType") String resourceType,
            @Param("metadataScope") String metadataScope,
            @Param("sourceAppCode") String sourceAppCode,
            @Param("sourceTenantCode") String sourceTenantCode,
            @Param("resourceCode") String resourceCode,
            @Param("originDomain") String originDomain,
            @Param("sourceVersion") String sourceVersion,
            @Param("portableDigest") String portableDigest,
            @Param("createdAt") Instant createdAt
    );

    @Select("""
            select id, app_id, target_code, target_environment_id, target_app_code,
                   service_base_url, status, version_no
            from metadata_release_target
            where app_id = #{appId} and id = #{targetId}
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "app_id", javaType = Long.class),
            @Arg(column = "target_code", javaType = String.class),
            @Arg(column = "target_environment_id", javaType = String.class),
            @Arg(column = "target_app_code", javaType = String.class),
            @Arg(column = "service_base_url", javaType = String.class),
            @Arg(column = "status", javaType = String.class),
            @Arg(column = "version_no", javaType = long.class)
    })
    Optional<TargetRow> findTarget(
            @Param("appId") Long appId,
            @Param("targetId") Long targetId
    );

    @Select("""
            select id, app_id, target_code, target_environment_id, target_app_code,
                   service_base_url, status, version_no
            from metadata_release_target
            where app_id = #{appId}
            order by target_code, id
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "app_id", javaType = Long.class),
            @Arg(column = "target_code", javaType = String.class),
            @Arg(column = "target_environment_id", javaType = String.class),
            @Arg(column = "target_app_code", javaType = String.class),
            @Arg(column = "service_base_url", javaType = String.class),
            @Arg(column = "status", javaType = String.class),
            @Arg(column = "version_no", javaType = long.class)
    })
    java.util.List<TargetRow> findTargets(@Param("appId") Long appId);

    @Select("select count(*) from metadata_release_target where app_id = #{appId}")
    long countTargets(@Param("appId") Long appId);

    @Select("""
            select id, app_id, target_code, target_environment_id, target_app_code,
                   service_base_url, status, version_no
            from metadata_release_target
            where app_id = #{appId}
            order by id desc
            limit #{limit} offset #{offset}
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "app_id", javaType = Long.class),
            @Arg(column = "target_code", javaType = String.class),
            @Arg(column = "target_environment_id", javaType = String.class),
            @Arg(column = "target_app_code", javaType = String.class),
            @Arg(column = "service_base_url", javaType = String.class),
            @Arg(column = "status", javaType = String.class),
            @Arg(column = "version_no", javaType = long.class)
    })
    java.util.List<TargetRow> findTargetPage(
            @Param("appId") Long appId,
            @Param("offset") long offset,
            @Param("limit") int limit
    );

    @Insert("""
            insert into metadata_release_origin (
                id, app_id, origin_code, origin_domain, display_name, status,
                created_by_type, created_by_id, created_execution_reference, created_at,
                updated_by_type, updated_by_id, updated_execution_reference, updated_at,
                version_no
            ) values (
                #{id}, #{appId}, #{originCode}, #{originDomain}, #{displayName}, 'ACTIVE',
                #{actorType}, #{actorId}, #{executionReference}, #{now},
                #{actorType}, #{actorId}, #{executionReference}, #{now}, 0
            )
            on conflict (app_id, origin_domain) do nothing
            """)
    int insertOrigin(
            @Param("id") Long id,
            @Param("appId") Long appId,
            @Param("originCode") String originCode,
            @Param("originDomain") String originDomain,
            @Param("displayName") String displayName,
            @Param("actorType") String actorType,
            @Param("actorId") Long actorId,
            @Param("executionReference") String executionReference,
            @Param("now") Instant now
    );

    @Select("""
            select id from metadata_release_origin
            where app_id = #{appId} and origin_domain = #{originDomain}
            """)
    Long findOriginId(
            @Param("appId") Long appId,
            @Param("originDomain") String originDomain
    );

    @Insert("""
            insert into metadata_release_promotion (
                id, app_id, target_id, bundle_id, idempotency_key,
                target_environment_id, state, requested_by_type, requested_by_id,
                request_execution_reference, created_at, updated_at, version_no
            ) values (
                #{id}, #{appId}, #{targetId}, #{bundleId}, #{idempotencyKey},
                #{targetEnvironmentId}, 'SENDING', #{actorType}, #{actorId},
                #{executionReference}, #{now}, #{now}, 0
            )
            on conflict (app_id, target_id, idempotency_key) do nothing
            """)
    int insertPromotion(
            @Param("id") Long id,
            @Param("appId") Long appId,
            @Param("targetId") Long targetId,
            @Param("bundleId") Long bundleId,
            @Param("idempotencyKey") String idempotencyKey,
            @Param("targetEnvironmentId") String targetEnvironmentId,
            @Param("actorType") String actorType,
            @Param("actorId") Long actorId,
            @Param("executionReference") String executionReference,
            @Param("now") Instant now
    );

    @Select("""
            select id, app_id, target_id, bundle_id, idempotency_key,
                   target_environment_id, target_installation_id, state, version_no,
                   delivery_outcome, confirmed_receipt_state, confirmed_bundle_digest
            from metadata_release_promotion
            where app_id = #{appId} and target_id = #{targetId}
              and idempotency_key = #{idempotencyKey}
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "app_id", javaType = Long.class),
            @Arg(column = "target_id", javaType = Long.class),
            @Arg(column = "bundle_id", javaType = Long.class),
            @Arg(column = "idempotency_key", javaType = String.class),
            @Arg(column = "target_environment_id", javaType = String.class),
            @Arg(column = "target_installation_id", javaType = Long.class),
            @Arg(column = "state", javaType = String.class),
            @Arg(column = "version_no", javaType = long.class),
            @Arg(column = "delivery_outcome", javaType = String.class),
            @Arg(column = "confirmed_receipt_state", javaType = String.class),
            @Arg(column = "confirmed_bundle_digest", javaType = String.class)
    })
    PromotionRow findPromotion(
            @Param("appId") Long appId,
            @Param("targetId") Long targetId,
            @Param("idempotencyKey") String idempotencyKey
    );

    @Update("""
            update metadata_release_promotion
            set target_installation_id = #{installationId},
                state = case when target_installation_id is null then #{state} else state end,
                executor_type = case when target_installation_id is null then #{actorType} else executor_type end,
                executor_id = case when target_installation_id is null then #{actorId} else executor_id end,
                executor_execution_reference = case when target_installation_id is null
                    then #{executionReference} else executor_execution_reference end,
                updated_at = case when target_installation_id is null then #{now} else updated_at end,
                version_no = version_no + case when target_installation_id is null then 1 else 0 end
            where app_id = #{appId} and id = #{promotionId}
              and delivery_outcome is distinct from 'CONFLICT'
              and (target_installation_id is null or target_installation_id = #{installationId})
            """)
    int updatePromotionReceipt(
            @Param("appId") Long appId,
            @Param("promotionId") Long promotionId,
            @Param("installationId") Long installationId,
            @Param("state") String state,
            @Param("actorType") String actorType,
            @Param("actorId") Long actorId,
            @Param("executionReference") String executionReference,
            @Param("now") Instant now
    );

    @Update("""
            update metadata_release_promotion
            set delivery_outcome='COMPLETE',confirmed_receipt_state=coalesce(confirmed_receipt_state,#{receiptState}),
                confirmed_bundle_digest=coalesce(confirmed_bundle_digest,#{bundleDigest}),
                delivery_settled_at=coalesce(delivery_settled_at,#{now})
            where app_id=#{appId} and id=#{promotionId} and target_installation_id=#{installationId}
              and (delivery_outcome is null or (delivery_outcome='COMPLETE' and confirmed_bundle_digest=#{bundleDigest}))
            """)
    int completePromotion(@Param("appId") Long appId, @Param("promotionId") Long promotionId,
            @Param("installationId") Long installationId, @Param("receiptState") String receiptState,
            @Param("bundleDigest") String bundleDigest, @Param("now") Instant now);

    @Update("""
            update metadata_release_promotion
            set delivery_outcome='CONFLICT',delivery_settled_at=coalesce(delivery_settled_at,#{now})
            where app_id=#{appId} and id=#{promotionId}
              and (delivery_outcome is null or delivery_outcome='CONFLICT')
            """)
    int recordPromotionConflict(@Param("appId") Long appId, @Param("promotionId") Long promotionId, @Param("now") Instant now);

    @Select("""
            select i.id, i.bundle_id, b.bundle_digest, i.state, i.requested_by_id, i.operation_tenant_id, i.request_key
            from metadata_release_installation i
            join metadata_release_bundle b on b.app_id = i.app_id and b.id = i.bundle_id
            where i.app_id = #{appId} and i.request_key = #{requestKey}
              and i.supersedes_installation_id is null
            """)
    @ConstructorArgs({
            @Arg(column = "id", javaType = Long.class),
            @Arg(column = "bundle_id", javaType = Long.class),
            @Arg(column = "bundle_digest", javaType = String.class),
            @Arg(column = "state", javaType = String.class),
            @Arg(column = "requested_by_id", javaType = Long.class),
            @Arg(column = "operation_tenant_id", javaType = Long.class),
            @Arg(column = "request_key", javaType = String.class)
    })
    InstallationReceiptRow findInstallationReceipt(
            @Param("appId") Long appId,
            @Param("requestKey") String requestKey
    );

    @Insert("""
            insert into metadata_release_installation (
                id, app_id, bundle_id, operation_tenant_id, binding_set_digest, request_key, content_digest,
                state, plan_revision, requested_by_type, requested_by_id,
                request_execution_reference, created_at, updated_at, version_no
            ) values (
                #{id}, #{appId}, #{bundleId}, #{operationTenantId}, #{bindingSetDigest}, #{requestKey},
                #{contentDigest}, 'RECEIVED', 0, #{actorType}, #{actorId},
                #{executionReference}, #{now}, #{now}, 0
            )
            on conflict (app_id, request_key) do nothing
            """)
    int insertInstallation(
            @Param("id") Long id,
            @Param("appId") Long appId,
            @Param("bundleId") Long bundleId,
            @Param("operationTenantId") Long operationTenantId,
            @Param("bindingSetDigest") String bindingSetDigest,
            @Param("requestKey") String requestKey,
            @Param("contentDigest") String contentDigest,
            @Param("actorType") String actorType,
            @Param("actorId") Long actorId,
            @Param("executionReference") String executionReference,
            @Param("now") Instant now
    );

    record BundleIdentityRow(Long id, String originBundleKey, String bundleDigest) {
    }

    record BundleHistoryRow(
            Long id,
            String rootsJson,
            String bundleDigest,
            int artifactCount,
            Instant createdAt,
            long pushCount,
            long receivedCount
    ) {
    }

    record TargetRow(
            Long id,
            Long appId,
            String targetCode,
            String targetEnvironmentId,
            String targetAppCode,
            String serviceBaseUrl,
            String status,
            long versionNo
    ) {
    }

    record PromotionRow(
            Long id,
            Long appId,
            Long targetId,
            Long bundleId,
            String idempotencyKey,
            String targetEnvironmentId,
            Long targetInstallationId,
            String state,
            long versionNo,
            String deliveryOutcome,
            String confirmedReceiptState,
            String confirmedBundleDigest
    ) {
    }

    record InstallationReceiptRow(
            Long id,
            Long bundleId,
            String bundleDigest,
            String state,
            Long requestedById,
            Long operationTenantId,
            String requestKey
    ) {
    }
}
