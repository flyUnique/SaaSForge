package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import java.time.Instant;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository.Scope;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

@Mapper
public interface InstallationMaterialMapper {
    String SCOPE = "app_id=#{scope.appId} and operation_tenant_id=#{scope.operationTenantId} and installation_id=#{scope.installationId} and plan_revision=#{scope.planRevision}";

    @Select("select material_json::text from metadata_installation_material where " + SCOPE + " and artifact_digest=#{digest}")
    List<String> find(@Param("scope") Scope scope, @Param("digest") String digest);
    @Select("select material_json::text from metadata_installation_material where " + SCOPE + " and material_digest=#{reference.materialDigest} limit 2")
    List<String> byNativeReference(@Param("scope") Scope scope, @Param("reference") io.saasforge.metadata.installation.NativeInstallationReference reference);
    @Select("select material_json::text from metadata_installation_material where " + SCOPE + " and id=#{id}")
    String byId(@Param("scope") Scope scope, @Param("id") Long id);
    @Select("select material_json::text from metadata_installation_material where " + SCOPE + " order by id")
    List<String> list(@Param("scope") Scope scope);
    @Select("select preparation_mode from metadata_installation_material where " + SCOPE + " and id=#{id}")
    String mode(@Param("scope") Scope scope, @Param("id") Long id);
    @Select("select id from metadata_release_installation where app_id=#{scope.appId} and operation_tenant_id=#{scope.operationTenantId} and id=#{scope.installationId} and plan_revision=#{scope.planRevision} for update")
    Long lockInstallation(@Param("scope") Scope scope);

    @Insert("""
            insert into metadata_installation_material(id,app_id,operation_tenant_id,installation_id,plan_revision,bundle_id,artifact_id,
                artifact_digest,source_metadata_scope,owner_scope,owner_app_id,owner_tenant_id,preparation_mode,material_digest,
                dependency_digest,binding_digest,files_digest,material_json,
                requested_by_type,requested_by_id,requested_execution_reference,executor_type,executor_id,execution_reference,created_at)
            select #{m.id},i.app_id,i.operation_tenant_id,i.id,i.plan_revision,i.bundle_id,a.id,a.portable_digest,a.metadata_scope,
                #{m.owner.scope},#{m.owner.appId},#{m.owner.tenantId},#{mode},#{m.materialDigest},
                #{m.dependenciesDigest},#{m.bindingDigest},#{m.filesDigest},cast(#{json} as jsonb),
                #{m.requestedBy.type},#{m.requestedBy.id},#{m.requestedBy.executionReference},#{m.preparedBy.type},#{m.preparedBy.id},#{m.preparedBy.executionReference},#{m.createdAt}
            from metadata_release_installation i join metadata_release_bundle b on b.app_id=i.app_id and b.id=i.bundle_id
                join metadata_release_artifact a on a.app_id=i.app_id and a.bundle_id=i.bundle_id
            where i.app_id=#{m.appId} and i.operation_tenant_id=#{m.operationTenantId} and i.id=#{m.installationId}
                and i.plan_revision=#{m.planRevision} and b.schema_version=2 and i.state in ('READY_TO_INSTALL','INSTALLING')
                and a.portable_digest=#{m.artifact.ref.portableDigest} and a.resource_type=#{m.artifact.ref.key.resourceType}
                and a.metadata_scope=#{m.artifact.ref.key.metadataScope} and a.resource_code=#{m.artifact.ref.key.resourceCode}
                and a.origin_domain=#{m.artifact.ref.originDomain} and a.source_version=#{m.artifact.ref.version}
                and a.source_app_code is not distinct from cast(#{m.artifact.ref.key.appCode} as varchar)
                and a.source_tenant_code is not distinct from cast(#{m.artifact.ref.key.tenantCode} as varchar)
            """)
    int insert(@Param("m") InstallationMaterial material, @Param("mode") PreparationMode mode, @Param("json") String json);

    @Insert("""
            insert into metadata_installation_material_dependency(app_id,installation_id,plan_revision,material_id,dependency_material_id,reference_json)
            values(#{m.appId},#{m.installationId},#{m.planRevision},#{m.id},#{dependency},cast(#{reference} as jsonb))
            """)
    int dependency(@Param("m") InstallationMaterial material, @Param("dependency") Long dependency, @Param("reference") String reference);
    @Insert("""
            insert into metadata_installation_material_file(app_id,installation_id,plan_revision,material_id,logical_key,transfer_id,native_file_id)
            select #{m.appId},#{m.installationId},#{m.planRevision},#{m.id},#{key},a.id,a.native_file_id
            from metadata_release_attachment a where a.app_id=#{m.appId} and a.installation_id=#{m.installationId}
                and a.artifact_digest=#{m.artifact.ref.portableDigest} and a.logical_key=#{key} and a.purpose='MATERIALIZED'
                and a.owner_scope=#{m.owner.scope} and a.owner_app_id is not distinct from cast(#{m.owner.appId} as bigint)
                and a.owner_tenant_id is not distinct from cast(#{m.owner.tenantId} as bigint) and a.state='AVAILABLE' and a.native_file_id=#{fileId}
            """)
    int file(@Param("m") InstallationMaterial material, @Param("key") String key, @Param("fileId") Long fileId);

    @Insert("""
            insert into metadata_installation_native_candidate(id,app_id,installation_id,plan_revision,material_id,native_resource_id,native_version_id,
                native_revision,candidate_digest,candidate_json)
            values(#{id},#{m.appId},#{m.installationId},#{m.planRevision},#{m.id},#{candidate.resourceId},#{candidate.versionId},
                cast(#{revision} as jsonb),#{digest},cast(#{json} as jsonb)) on conflict(material_id,candidate_digest) do nothing
            """)
    int candidate(@Param("id") Long id, @Param("m") InstallationMaterial material, @Param("candidate") NativeCandidateRef candidate,
            @Param("digest") String digest, @Param("json") String json,@Param("revision") String revision);
    String OWNED_SCOPE = "m.app_id=#{scope.appId} and m.operation_tenant_id=#{scope.operationTenantId} and m.installation_id=#{scope.installationId} and m.plan_revision=#{scope.planRevision}";
    @Select("select c.candidate_json::text from metadata_installation_native_candidate c join metadata_installation_material m on m.app_id=c.app_id and m.id=c.material_id where " + OWNED_SCOPE + " and m.id=#{id} order by c.id")
    List<String> candidates(@Param("scope") Scope scope, @Param("id") Long id);

    @Insert("""
            insert into metadata_installation_gate_evidence(id,app_id,installation_id,plan_revision,material_id,gate_kind,outcome,target_digest,
                validator_version,actor_type,actor_id,execution_reference,issued_at,expires_at,evidence_json)
            values(#{e.id},#{m.appId},#{m.installationId},#{m.planRevision},#{m.id},#{e.kind},#{e.outcome},#{e.subject.targetDigest},
                #{e.validatorVersion},#{e.actor.type},#{e.actor.id},#{e.actor.executionReference},#{e.issuedAt},#{e.expiresAt},cast(#{json} as jsonb))
            on conflict(id) do nothing
            """)
    int insertEvidence(@Param("m") InstallationMaterial material, @Param("e") GateEvidence evidence, @Param("json") String json);
    @Select("select e.evidence_json::text from metadata_installation_gate_evidence e join metadata_installation_material m on m.app_id=e.app_id and m.id=e.material_id where " + OWNED_SCOPE + " and m.id=#{id} order by e.issued_at,e.id")
    List<String> evidence(@Param("scope") Scope scope, @Param("id") Long id);

    @Insert("""
            insert into metadata_installation_preparation(id,app_id,operation_tenant_id,installation_id,plan_revision,material_id,
                candidate_digest,preparation_digest,preparation_json,executor_type,executor_id,execution_reference,prepared_at)
            values(#{id},#{m.appId},#{m.operationTenantId},#{m.installationId},#{m.planRevision},#{m.id},#{candidateDigest},#{digest},
                cast(#{json} as jsonb),#{executor.type},#{executor.id},#{executor.executionReference},#{time})
            """)
    int preparation(@Param("id") Long id,@Param("m") InstallationMaterial material,@Param("candidateDigest") String candidateDigest,
            @Param("digest") String digest,@Param("json") String json,@Param("executor") ReleaseActor executor,@Param("time") Instant time);
    @Select("select p.preparation_json::text from metadata_installation_preparation p join metadata_installation_material m on m.app_id=p.app_id and m.id=p.material_id where "
            + OWNED_SCOPE + " and m.id=#{id} order by p.prepared_at desc,p.id desc limit 1")
    String preparationByMaterial(@Param("scope") Scope scope,@Param("id") Long materialId);
}
