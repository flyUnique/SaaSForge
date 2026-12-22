package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Head;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Publication;
import io.saasforge.dataexchange.application.release.ExchangePreparationInput;
import io.saasforge.dataexchange.application.release.ExchangeReuseSelection;
import io.saasforge.dataexchange.application.release.ExchangeRestoration;
import io.saasforge.dataexchange.application.release.ExchangeRestorationPlan;
import io.saasforge.dataexchange.application.release.ExchangeWorkbookReservation;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeInstallationReference;

import io.saasforge.dataexchange.application.release.ExchangeCandidateRef;
import io.saasforge.dataexchange.application.release.ExchangeCandidateReview;
import io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService.Validation;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

public interface ExchangeInstallationCandidateMapper {
    @Select("select snapshot_json::text from exchange_installation_reuse where app_id=#{appId} and preparation_key=#{key}")
    String selectReuse(@Param("appId") Long appId, @Param("key") String key);

    @Select("""
            select snapshot_json::text from exchange_installation_reuse
            where app_id=#{owner.appId} and owner_scope=#{owner.scope}
                and owner_tenant_id is not distinct from #{owner.tenantId,jdbcType=BIGINT}
                and resource_type=#{type} and installation_id=#{installation.installationId}
                and plan_revision=#{installation.planRevision} and operation_tenant_id=#{operationTenantId} and version_id=#{versionId}
            order by selected_at desc,id desc limit 1
            """)
    String selectReuseByVersion(@Param("owner") NativeMetadataOwner owner, @Param("type") ExchangeResourceType type,
            @Param("installation") NativeInstallationReference installation, @Param("operationTenantId") Long operationTenantId,
            @Param("versionId") Long versionId);

    @Insert("""
            insert into exchange_installation_reuse(id,app_id,owner_scope,owner_tenant_id,resource_type,resource_id,version_id,
                installation_id,plan_revision,material_digest,operation_tenant_id,step_key,preparation_key,selected_by,selected_at,snapshot_json)
            values(#{id},#{fact.ref.owner.appId},#{fact.ref.owner.scope},#{fact.ref.owner.tenantId,jdbcType=BIGINT},#{fact.ref.type},
                #{fact.ref.resourceId},#{fact.ref.versionId},#{fact.ref.preparation.installationId},#{fact.ref.preparation.planRevision},
                #{fact.ref.preparation.materialDigest},#{fact.ref.operationTenantId},#{fact.ref.stepKey},#{fact.input.preparationKey},
                #{fact.selectedBy},#{fact.selectedAt},cast(#{snapshot} as jsonb))
            """)
    int insertReuse(@Param("id") Long id, @Param("fact") ExchangeReuseSelection fact, @Param("snapshot") String snapshot);

    @Select("""
            select binding_snapshot->'ref' as ref_json from exchange_installation_candidate
            where app_id=#{owner.appId} and owner_scope=#{owner.scope}
                and owner_tenant_id is not distinct from #{owner.tenantId,jdbcType=BIGINT}
                and resource_type=#{type} and version_id=#{versionId}
            """)
    String selectVersionRef(@Param("owner") NativeMetadataOwner owner,
            @Param("type") ExchangeResourceType type, @Param("versionId") Long versionId);

    @Select("""
            <script>
            select id from <choose>
              <when test="type.name() == 'DATA_SOURCE'">exchange_data_source</when>
              <when test="type.name() == 'QUERY'">exchange_query</when>
              <when test="type.name() == 'TEMPLATE'">exchange_template</when>
            </choose>
            where app_id=#{owner.appId} and id=#{resourceId}
              and ((#{owner.scope}='APP' and metadata_scope='APP' and tenant_id is null)
                   or (#{owner.scope}='TENANT' and metadata_scope='TENANT' and tenant_id=#{owner.tenantId,jdbcType=BIGINT}))
            for update
            </script>
            """)
    Long lockOwnedResource(@Param("owner") NativeMetadataOwner owner,
            @Param("type") ExchangeResourceType type, @Param("resourceId") Long resourceId);

    @Insert("""
            insert into exchange_installation_restoration_validation(id,app_id,installation_id,operation_tenant_id,
                resource_type,version_id,plan_digest,validated_by,validated_at,expires_at,snapshot_json)
            values(#{id},#{plan.ref.owner.appId},#{plan.ref.preparation.installationId},#{plan.ref.operationTenantId},
                #{plan.ref.type},#{plan.ref.versionId},#{digest},#{plan.validatedBy},#{plan.validatedAt},#{plan.expiresAt},cast(#{snapshot} as jsonb))
            """)
    int insertRestorationValidation(@Param("id") Long id,
            @Param("plan") ExchangeRestorationPlan plan,
            @Param("digest") String digest, @Param("snapshot") String snapshot);

    @Select("""
            select p.snapshot_json::text from exchange_installation_restoration_validation p
            join exchange_installation_publication c using(app_id,installation_id,operation_tenant_id,resource_type,version_id)
            where c.snapshot_json->'ref'=cast(#{refJson} as jsonb) and p.plan_digest=#{digest}
            """)
    String selectRestorationValidation(@Param("refJson") String refJson, @Param("digest") String digest);

    @Select("""
            select r.snapshot_json::text from exchange_installation_restoration r
            join exchange_installation_publication c using(app_id,installation_id,operation_tenant_id,resource_type,version_id)
            where c.snapshot_json->'ref'=cast(#{refJson} as jsonb)
            """)
    String selectRestoration(@Param("refJson") String refJson);

    @Insert("""
            insert into exchange_installation_restoration(id,app_id,installation_id,operation_tenant_id,resource_type,version_id,
                plan_digest,restored_by,restored_at,snapshot_json)
            values(#{id},#{fact.plan.ref.owner.appId},#{fact.plan.ref.preparation.installationId},#{fact.plan.ref.operationTenantId},
                #{fact.plan.ref.type},#{fact.plan.ref.versionId},#{digest},#{fact.restoredBy},#{fact.restoredAt},cast(#{snapshot} as jsonb))
            """)
    int insertRestoration(@Param("id") Long id,
            @Param("fact") ExchangeRestoration fact,
            @Param("digest") String digest, @Param("snapshot") String snapshot);

    @Insert("""
            insert into exchange_installation_file_reservation(app_id, version_id, resource_id, file_tenant_id, reserved_by,
                reserved_at, expires_at, snapshot_json)
            values(#{reservation.ref.owner.appId},#{reservation.ref.versionId},#{reservation.ref.resourceId},#{reservation.fileTenantId},
                #{reservation.reservedBy},#{reservation.reservedAt},#{reservation.expiresAt},cast(#{snapshot} as jsonb))
            """)
    int reserveWorkbook(@Param("reservation") ExchangeWorkbookReservation reservation,
                        @Param("snapshot") String snapshot);

    @Select("""
            select snapshot_json::text from exchange_installation_file_reservation r
            where app_id=#{appId} and file_tenant_id=#{fileTenantId} and version_id=#{versionId}
                and reserved_at <= clock_timestamp() and expires_at > clock_timestamp()
                and not exists(select 1 from exchange_template_version v where v.id=r.version_id)
            """)
    String selectWorkbookReservation(@Param("appId") Long appId, @Param("fileTenantId") Long fileTenantId, @Param("versionId") Long versionId);

    @Select("""
            select c.binding_snapshot->'ref' as ref_json, i.input_json::text, i.input_digest
            from exchange_installation_input i join exchange_installation_candidate c
                on c.app_id=i.app_id and c.installation_id=i.installation_id and c.operation_tenant_id=i.operation_tenant_id
                and c.resource_type=i.resource_type and c.version_id=i.version_id
            where i.preparation_key=#{key} and c.app_id=#{appId}
            """)
    PreparationRow selectPreparation(@Param("appId") Long appId, @Param("key") String key);

    @Insert("""
            insert into exchange_installation_input(app_id, installation_id, operation_tenant_id, resource_type,
                version_id, preparation_key, input_json, input_digest)
            values(#{input.ref.owner.appId},#{input.ref.preparation.installationId},#{input.ref.operationTenantId},
                #{input.ref.type},#{input.ref.versionId},#{input.preparationKey},cast(#{input.inputJson} as jsonb),#{input.inputDigest})
            """)
    int insertPreparation(@Param("input") ExchangePreparationInput input);

    record PreparationRow(String refJson, String inputJson, String inputDigest) { }

    @Select("select clock_timestamp()")
    Instant validationTime();

    @Select("""
            <script>
            select id from <choose>
              <when test="ref.type.name() == 'DATA_SOURCE'">exchange_data_source</when>
              <when test="ref.type.name() == 'QUERY'">exchange_query</when>
              <when test="ref.type.name() == 'TEMPLATE'">exchange_template</when>
            </choose>
            where app_id=#{ref.owner.appId} and id=#{ref.resourceId}
              and ((#{ref.owner.scope}='APP' and metadata_scope='APP' and tenant_id is null)
                   or (#{ref.owner.scope}='TENANT' and metadata_scope='TENANT' and tenant_id=#{ref.owner.tenantId,jdbcType=BIGINT}))
            for update
            </script>
            """)
    Long lockParent(@Param("ref") ExchangeCandidateRef ref);

    @Select("""
            <script>
            select c.content_digest, c.binding_digest, c.binding_snapshot::text, v.status, v.created_by, v.last_edited_by, v.created_at
            from exchange_installation_candidate c
            <choose>
              <when test="ref.type.name() == 'DATA_SOURCE'">join exchange_data_source p on p.id=c.resource_id join exchange_data_source_version v on v.data_source_id=p.id and v.id=c.version_id</when>
              <when test="ref.type.name() == 'QUERY'">join exchange_query p on p.id=c.resource_id join exchange_query_version v on v.query_id=p.id and v.id=c.version_id</when>
              <when test="ref.type.name() == 'TEMPLATE'">join exchange_template p on p.id=c.resource_id join exchange_template_version v on v.template_id=p.id and v.id=c.version_id</when>
            </choose>
            where c.app_id=#{ref.owner.appId} and c.owner_scope=#{ref.owner.scope}
              and c.owner_tenant_id is not distinct from #{ref.owner.tenantId,jdbcType=BIGINT}
              and c.resource_type=#{ref.type} and c.resource_id=#{ref.resourceId} and c.version_id=#{ref.versionId}
              and c.installation_id=#{ref.preparation.installationId} and c.plan_revision=#{ref.preparation.planRevision}
              and c.material_digest=#{ref.preparation.materialDigest} and c.operation_tenant_id=#{ref.operationTenantId} and c.step_key=#{ref.stepKey}
              and p.app_id=c.app_id and v.content_digest=c.content_digest
              and ((c.owner_scope='APP' and p.metadata_scope='APP' and p.tenant_id is null)
                   or (c.owner_scope='TENANT' and p.metadata_scope='TENANT' and p.tenant_id=c.owner_tenant_id))
            </script>
            """)
    CandidateRow selectCandidate(@Param("ref") ExchangeCandidateRef ref);

    @Select("""
            <script>
            select c.content_digest, c.binding_digest, c.binding_snapshot::text, v.status, v.created_by, v.last_edited_by, v.created_at
            from exchange_installation_candidate c
            <choose>
              <when test="ref.type.name() == 'DATA_SOURCE'">join exchange_data_source p on p.id=c.resource_id join exchange_data_source_version v on v.data_source_id=p.id and v.id=c.version_id</when>
              <when test="ref.type.name() == 'QUERY'">join exchange_query p on p.id=c.resource_id join exchange_query_version v on v.query_id=p.id and v.id=c.version_id</when>
              <when test="ref.type.name() == 'TEMPLATE'">join exchange_template p on p.id=c.resource_id join exchange_template_version v on v.template_id=p.id and v.id=c.version_id</when>
            </choose>
            where c.app_id=#{ref.owner.appId} and c.owner_scope=#{ref.owner.scope}
              and c.owner_tenant_id is not distinct from #{ref.owner.tenantId,jdbcType=BIGINT}
              and c.resource_type=#{ref.type} and c.resource_id=#{ref.resourceId} and c.version_id=#{ref.versionId}
              and c.installation_id=#{ref.preparation.installationId} and c.plan_revision=#{ref.preparation.planRevision}
              and c.material_digest=#{ref.preparation.materialDigest} and c.operation_tenant_id=#{ref.operationTenantId} and c.step_key=#{ref.stepKey}
              and p.app_id=c.app_id and v.content_digest=c.content_digest
              and ((c.owner_scope='APP' and p.metadata_scope='APP' and p.tenant_id is null)
                   or (c.owner_scope='TENANT' and p.metadata_scope='TENANT' and p.tenant_id=c.owner_tenant_id))
            for update of c,p,v
            </script>
            """)
    CandidateRow lockCandidate(@Param("ref") ExchangeCandidateRef ref);

    @Insert("""
            insert into exchange_installation_candidate(app_id,owner_scope,owner_tenant_id,resource_type,resource_id,version_id,
                installation_id,plan_revision,material_digest,operation_tenant_id,step_key,content_digest,binding_digest,binding_snapshot,sealed_by,sealed_at)
            values(#{ref.owner.appId},#{ref.owner.scope},#{ref.owner.tenantId,jdbcType=BIGINT},#{ref.type},#{ref.resourceId},#{ref.versionId},
                #{ref.preparation.installationId},#{ref.preparation.planRevision},#{ref.preparation.materialDigest},#{ref.operationTenantId},#{ref.stepKey},#{contentDigest},#{bindingDigest},cast(#{bindingSnapshot} as jsonb),#{actorId},#{now})
            """)
    int insertSeal(@Param("ref") ExchangeCandidateRef ref, @Param("contentDigest") String contentDigest,
                   @Param("bindingDigest") String bindingDigest, @Param("bindingSnapshot") String bindingSnapshot, @Param("actorId") Long actorId, @Param("now") Instant now);

    @Select("""
            select snapshot_json::text from exchange_installation_candidate_review c where c.app_id=#{ref.owner.appId} and c.owner_scope=#{ref.owner.scope}
              and c.owner_tenant_id is not distinct from #{ref.owner.tenantId,jdbcType=BIGINT}
              and c.resource_type=#{ref.type} and c.resource_id=#{ref.resourceId} and c.version_id=#{ref.versionId}
              and c.installation_id=#{ref.preparation.installationId} and c.plan_revision=#{ref.preparation.planRevision}
              and c.material_digest=#{ref.preparation.materialDigest} and c.operation_tenant_id=#{ref.operationTenantId} and c.step_key=#{ref.stepKey}
            """)
    String selectReview(@Param("ref") ExchangeCandidateRef ref);

    @Select("""
            <script>
            select p.current_published_version_id,p.enabled,to_jsonb(p)::text as parent_snapshot,
                coalesce((select jsonb_agg(jsonb_build_array(v.id,v.status,v.content_digest,v.last_edited_by,v.submitted_by,v.submitted_at) order by v.id)
                    from <choose>
                        <when test="ref.type.name() == 'DATA_SOURCE'">exchange_data_source_version v where v.data_source_id=p.id</when>
                        <when test="ref.type.name() == 'QUERY'">exchange_query_version v where v.query_id=p.id</when>
                        <when test="ref.type.name() == 'TEMPLATE'">exchange_template_version v where v.template_id=p.id</when>
                    </choose> and v.status in ('DRAFT','PENDING_REVIEW')),'[]'::jsonb)::text as open_snapshot,
                exists(select 1 from <choose>
                    <when test="ref.type.name() == 'DATA_SOURCE'">exchange_data_source_version v where v.data_source_id=p.id</when>
                    <when test="ref.type.name() == 'QUERY'">exchange_query_version v where v.query_id=p.id</when>
                    <when test="ref.type.name() == 'TEMPLATE'">exchange_template_version v where v.template_id=p.id</when>
                </choose> and v.source='CODE') as code_owned
            from <choose>
                <when test="ref.type.name() == 'DATA_SOURCE'">exchange_data_source p</when>
                <when test="ref.type.name() == 'QUERY'">exchange_query p</when>
                <when test="ref.type.name() == 'TEMPLATE'">exchange_template p</when>
            </choose>
            where p.app_id=#{ref.owner.appId} and p.id=#{ref.resourceId}
                and ((#{ref.owner.scope}='APP' and p.metadata_scope='APP' and p.tenant_id is null)
                    or (#{ref.owner.scope}='TENANT' and p.metadata_scope='TENANT' and p.tenant_id=#{ref.owner.tenantId,jdbcType=BIGINT}))
            </script>
            """)
    HeadRow selectHead(@Param("ref") ExchangeCandidateRef ref);

    @Update("""
            <script>
            update <choose>
                <when test="ref.type.name() == 'DATA_SOURCE'">exchange_data_source</when>
                <when test="ref.type.name() == 'QUERY'">exchange_query</when>
                <when test="ref.type.name() == 'TEMPLATE'">exchange_template</when>
            </choose>
            set current_published_version_id=#{versionId,jdbcType=BIGINT},enabled=#{enabled},updated_at=#{now}
                <if test="ref.type.name() != 'TEMPLATE'">,state_version=state_version+1</if>
            where app_id=#{ref.owner.appId} and id=#{ref.resourceId}
                and current_published_version_id is not distinct from #{expected.currentPublishedVersionId,jdbcType=BIGINT}
                and enabled=#{expected.enabled}
                and ((#{ref.owner.scope}='APP' and metadata_scope='APP' and tenant_id is null)
                    or (#{ref.owner.scope}='TENANT' and metadata_scope='TENANT' and tenant_id=#{ref.owner.tenantId,jdbcType=BIGINT}))
            </script>
            """)
    int advanceHead(@Param("ref") ExchangeCandidateRef ref,
                    @Param("expected") Head expected,
                    @Param("versionId") Long versionId, @Param("enabled") boolean enabled, @Param("now") Instant now);

    @Select("""
            select snapshot_json::text from exchange_installation_publication c
            where c.app_id=#{ref.owner.appId} and c.owner_scope=#{ref.owner.scope}
                and c.owner_tenant_id is not distinct from #{ref.owner.tenantId,jdbcType=BIGINT}
                and c.resource_type=#{ref.type} and c.resource_id=#{ref.resourceId} and c.version_id=#{ref.versionId}
                and c.installation_id=#{ref.preparation.installationId} and c.plan_revision=#{ref.preparation.planRevision}
                and c.material_digest=#{ref.preparation.materialDigest} and c.operation_tenant_id=#{ref.operationTenantId} and c.step_key=#{ref.stepKey}
            """)
    String selectPublication(@Param("ref") ExchangeCandidateRef ref);

    @Insert("""
            insert into exchange_installation_publication(id,app_id,owner_scope,owner_tenant_id,resource_type,resource_id,version_id,
                installation_id,plan_revision,material_digest,operation_tenant_id,step_key,subject_digest,disposition,published_by,published_at,snapshot_json)
            values(#{id},#{fact.ref.owner.appId},#{fact.ref.owner.scope},#{fact.ref.owner.tenantId,jdbcType=BIGINT},#{fact.ref.type},
                #{fact.ref.resourceId},#{fact.ref.versionId},#{fact.ref.preparation.installationId},#{fact.ref.preparation.planRevision},
                #{fact.ref.preparation.materialDigest},#{fact.ref.operationTenantId},#{fact.ref.stepKey},#{fact.subjectDigest},
                #{fact.disposition},#{fact.publishedBy},#{fact.publishedAt},cast(#{snapshot} as jsonb))
            """)
    int insertPublication(@Param("id") Long id,
            @Param("fact") Publication fact,
            @Param("snapshot") String snapshot);

    record HeadRow(Long currentPublishedVersionId, boolean enabled, String parentSnapshot, String openSnapshot, boolean codeOwned) { }

    @Select("""
            select snapshot_json::text from exchange_installation_validation c
            where c.app_id=#{ref.owner.appId} and c.owner_scope=#{ref.owner.scope}
              and c.owner_tenant_id is not distinct from #{ref.owner.tenantId,jdbcType=BIGINT}
              and c.resource_type=#{ref.type} and c.resource_id=#{ref.resourceId} and c.version_id=#{ref.versionId}
              and c.installation_id=#{ref.preparation.installationId} and c.plan_revision=#{ref.preparation.planRevision}
              and c.material_digest=#{ref.preparation.materialDigest} and c.operation_tenant_id=#{ref.operationTenantId} and c.step_key=#{ref.stepKey}
              and c.validation_contract='TARGET_BINDINGS_V1'
            order by validated_at desc,id desc limit 1
            """)
    String selectValidation(@Param("ref") ExchangeCandidateRef ref);

    @Insert("""
            insert into exchange_installation_validation(id,app_id,owner_scope,owner_tenant_id,resource_type,resource_id,version_id,
                installation_id,plan_revision,material_digest,operation_tenant_id,step_key,content_digest,binding_digest,
                subject_digest,validation_contract,validated_by,validated_at,expires_at,snapshot_json)
            values(#{id},#{proof.ref.owner.appId},#{proof.ref.owner.scope},#{proof.ref.owner.tenantId,jdbcType=BIGINT},#{proof.ref.type},
                #{proof.ref.resourceId},#{proof.ref.versionId},#{proof.ref.preparation.installationId},#{proof.ref.preparation.planRevision},
                #{proof.ref.preparation.materialDigest},#{proof.ref.operationTenantId},#{proof.ref.stepKey},#{contentDigest},#{bindingDigest},
                #{proof.subjectDigest},'TARGET_BINDINGS_V1',#{proof.validatedBy},#{proof.validatedAt},#{proof.expiresAt},cast(#{snapshot} as jsonb))
            """)
    int insertValidation(@Param("id") Long id, @Param("proof") Validation proof, @Param("contentDigest") String contentDigest,
                         @Param("bindingDigest") String bindingDigest, @Param("snapshot") String snapshot);

    @Insert("""
            insert into exchange_installation_candidate_review(app_id,owner_scope,owner_tenant_id,resource_type,resource_id,version_id,
                installation_id,plan_revision,material_digest,operation_tenant_id,step_key,content_digest,binding_digest,created_by,last_edited_by,created_at,
                submitted_by,submitted_at,snapshot_json)
            values(#{review.ref.owner.appId},#{review.ref.owner.scope},#{review.ref.owner.tenantId,jdbcType=BIGINT},#{review.ref.type},
                #{review.ref.resourceId},#{review.ref.versionId},#{review.ref.preparation.installationId},#{review.ref.preparation.planRevision},#{review.ref.preparation.materialDigest},#{review.ref.operationTenantId},#{review.ref.stepKey},
                #{review.contentDigest},#{review.bindingDigest},#{review.originAudit.createdBy},#{review.originAudit.lastEditedBy},#{review.originAudit.createdAt},
                #{review.submittedBy},#{review.submittedAt},cast(#{snapshot} as jsonb))
            """)
    int insertReview(@Param("review") ExchangeCandidateReview review, @Param("snapshot") String snapshot);

    @Update("""
            update exchange_installation_candidate_review c
            set outcome=#{review.decision.outcome},reviewed_by=#{review.decision.reviewedBy},reviewed_at=#{review.decision.reviewedAt},
                authority=#{review.decision.authority},reason=#{review.decision.reason,jdbcType=VARCHAR},snapshot_json=cast(#{snapshot} as jsonb)
            where c.app_id=#{review.ref.owner.appId} and c.owner_scope=#{review.ref.owner.scope}
              and c.owner_tenant_id is not distinct from #{review.ref.owner.tenantId,jdbcType=BIGINT}
              and c.resource_type=#{review.ref.type} and c.resource_id=#{review.ref.resourceId} and c.version_id=#{review.ref.versionId}
              and c.installation_id=#{review.ref.preparation.installationId} and c.plan_revision=#{review.ref.preparation.planRevision}
              and c.material_digest=#{review.ref.preparation.materialDigest} and c.operation_tenant_id=#{review.ref.operationTenantId} and c.step_key=#{review.ref.stepKey}
              and c.outcome is null and c.content_digest=#{review.contentDigest} and c.binding_digest=#{review.bindingDigest}
              and c.created_by=#{review.originAudit.createdBy} and c.last_edited_by=#{review.originAudit.lastEditedBy}
              and c.created_at=#{review.originAudit.createdAt} and c.submitted_by=#{review.submittedBy} and c.submitted_at=#{review.submittedAt}
            """)
    int decide(@Param("review") ExchangeCandidateReview review, @Param("snapshot") String snapshot);

    record CandidateRow(String contentDigest, String bindingDigest, String bindingSnapshot, String status, Long createdBy, Long lastEditedBy, Instant createdAt) { }
}
