package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import org.springframework.jdbc.core.JdbcTemplate;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.adapter.json.InstallationMaterialJson;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import java.util.List;
import java.util.Map;

final class CurrentMetadataFixture {
    private CurrentMetadataFixture() { }

    static void installation(JdbcTemplate jdbc, long app, long id) { installation(jdbc,app,id,1L); }

    static void installation(JdbcTemplate jdbc, long app, long id,long operationTenantId) {
        long bundle = 10000 + id;
        jdbc.update("""
                insert into metadata_release_bundle(id,app_id,schema_version,origin_bundle_key,bundle_digest,
                    root_count,artifact_count,payload_json,source_actor_type,source_actor_id,created_at)
                values(?,?,2,?,?,1,1,'{}','SYS_USER',31,now())
                """, bundle, app, "bundle-" + id, "%064x".formatted(bundle));
        jdbc.update("""
                insert into metadata_release_installation(id,app_id,bundle_id,operation_tenant_id,binding_set_digest,request_key,
                    content_digest,state,requested_by_type,requested_by_id,created_at,updated_at)
                values(?,?,?,?,repeat('a',64),?,repeat('a',64),'READY','SYS_USER',31,now(),now())
                """, id, app, bundle, operationTenantId, "installation-" + id);
    }

    static void releaseSet(JdbcTemplate jdbc, long app, long id, long installation, long mapping, long version) {
        jdbc.update("""
                insert into metadata_release_set(id,app_id,installation_id,release_domain,set_digest,state,
                    created_by_type,created_by_id,created_at)
                values(?,?,?,'reporting',?,'READY','SYS_USER',31,now())
                """, id, app, installation, "%064x".formatted(id));
        mapping(jdbc, app, installation, mapping, "report-" + mapping, "app-" + app, "sales", "reporting",
                version, version, "a".repeat(64));
        jdbc.update("""
                insert into metadata_release_set_member(id,app_id,release_set_id,mapping_id,resource_type,
                    portable_identity,portable_digest,local_resource_id,local_version_id,installed_digest,created_at)
                select ?,app_id,?,id,resource_type,portable_identity,portable_digest,local_resource_id,
                    local_version_id,installed_digest,now() from metadata_release_resource_mapping where app_id=? and id=?
                """, id + 20000, id, app, mapping);
    }

    static void mapping(JdbcTemplate jdbc, long app, long installation, long mapping, String portableIdentity,
            String sourceAppCode, String resourceCode, String originDomain, long resourceId, long versionId, String installedDigest) {
        Integer exists = jdbc.queryForObject("select count(*) from metadata_release_resource_mapping where app_id=? and id=?", Integer.class, app, mapping);
        if (exists == 0) {
            var material = mappingMaterial(jdbc, app, installation, mapping, sourceAppCode, resourceCode, originDomain);
            var candidate = new NativeCandidateRef(material.id(), installation, 1, material.artifact().ref(),
                    material.owner(), material.materialDigest(), resourceId, versionId, new NativeMetadataRevision.StateDigest(installedDigest),
                    installedDigest);
            var codec = new InstallationMaterialJson();
            jdbc.update("""
                    insert into metadata_installation_native_candidate(id,app_id,installation_id,plan_revision,material_id,
                        native_resource_id,native_version_id,native_revision,candidate_digest,candidate_json)
                    values(?,?,?,1,?,?,?,?::jsonb,?,?::jsonb)
                    """, 50000 + mapping, app, installation, material.id(), resourceId, versionId,
                    codec.writeRevision(candidate.revision()), candidate.contentDigest(), codec.writeCandidate(candidate));
            var reference = new PreparedArtifact.Reference(material.id(), installation, 1, material.artifact().ref(),
                    material.owner(), material.materialDigest(), PreparationMode.NATIVE_CANDIDATE, candidate);
            jdbc.update("""
                    insert into metadata_release_resource_mapping(id,app_id,portable_identity,resource_type,
                        metadata_scope,source_app_code,resource_code,origin_domain,source_version,portable_digest,
                        materialization_digest,local_resource_id,local_version_id,installed_digest,installed_at,execution_reference,
                        material_id,prepared_reference_json,reference_schema_version)
                    values(?,?,?,'REPORT_VERSION','APP',?,?,?,'1',?,
                        ?,?,?,?,now(),'test:installation',?,?::jsonb,2)
                    """, mapping, app, portableIdentity, sourceAppCode, resourceCode, originDomain, material.artifact().ref().portableDigest(),
                    material.materialDigest(), resourceId, versionId, installedDigest, material.id(), new InstallationMaterialJson().writeReference(reference));
        }
    }

    static void application(JdbcTemplate jdbc, long app, long id, long installation, Long reverts) {
        long previewId = 30000 + id;
        long tenant = jdbc.queryForObject("select operation_tenant_id from metadata_release_installation where app_id=? and id=?", Long.class, app, installation);
        var referenceJson = jdbc.queryForObject("select prepared_reference_json::text from metadata_release_resource_mapping "
                + "where app_id=? and material_id in (select id from metadata_installation_material where app_id=? and installation_id=?) "
                + "order by id limit 1", String.class, app, app, installation);
        var reference = new InstallationMaterialJson().readReference(referenceJson);
        var candidate = reference.candidate();
        var key = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey(
                reference.source().key().resourceType(), reference.owner(), reference.source().key().resourceCode());
        var emptyDigest = new PortableArtifactJson().digestValue(List.of());
        var before = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AbsentHead(key);
        var plan = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan(reference, List.of(), before,
                io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action.PUBLISH, candidate.contentDigest(),
                emptyDigest, null, List.of(), null, List.of());
        var nativeVersion = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion(reference.source(), key,
                candidate.resourceId(), candidate.versionId(), candidate.revision(), candidate.contentDigest(), emptyDigest, null);
        var state = new PortableArtifactJson().canonicalJson(Map.of("versionId", candidate.versionId().toString()));
        var after = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead(key, candidate.resourceId(),
                candidate.revision(), state, new PortableArtifactJson().digest(state));
        var item = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem(plan, nativeVersion, before, after);
        var operation = reverts == null ? io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY
                : io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.REVERT;
        var now = Instant.now();
        var reverse = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan(item, after, before,
                List.of(), true, emptyDigest, List.of());
        var preview = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Preview(2, previewId, installation,
                operation, reverts, emptyDigest, now.plusSeconds(3600), reverts == null ? List.of(plan) : List.of(),
                reverts == null ? List.of() : List.of(reverse), List.of());
        var receipt = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt(2, id, installation, operation,
                reverts, emptyDigest, List.of(item), now, 31L, "test action");
        var configuration = new org.apache.ibatis.session.Configuration(new org.apache.ibatis.mapping.Environment("controlled-current-application",
                new org.mybatis.spring.transaction.SpringManagedTransactionFactory(), jdbc.getDataSource()));
        configuration.addMapper(io.saasforge.metadatarelease.adapter.persistence.mybatis.MetadataApplicationMapper.class);
        var session = new org.mybatis.spring.SqlSessionTemplate(new org.apache.ibatis.session.SqlSessionFactoryBuilder().build(configuration));
        var repository = new io.saasforge.metadatarelease.adapter.persistence.mybatis.MybatisMetadataApplicationRepository(
                session.getMapper(io.saasforge.metadatarelease.adapter.persistence.mybatis.MetadataApplicationMapper.class), new tools.jackson.databind.json.JsonMapper());
        var actor = new ReleaseActor(PrincipalType.SYS_USER, 31L, "test:route-fixture");
        var access = new io.saasforge.metadatarelease.core.model.ReleaseAccess(app, "app-" + app, tenant, actor,
                new io.saasforge.security.SecurityContext(new io.saasforge.security.TenantContext(tenant, "tenant-" + tenant, "ORGANIZATION", "Test", 0),
                        new io.saasforge.security.AppContext(app, "app-" + app, "Test", 0),
                        new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 31L, "Test", "INTERNAL"),
                        java.util.Set.of(), java.util.Set.of(), List.of(), "current-application-fixture"));
        new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.getDataSource()))
                .executeWithoutResult(status -> {
                    repository.insertPreview(access, new io.saasforge.metadatarelease.port.MetadataApplicationRepository.StoredPreview(preview,
                            emptyDigest, Map.of("REPORT_VERSION", "1"), 31L));
                    repository.insertReceipt(access, new io.saasforge.metadatarelease.port.MetadataApplicationRepository.StoredReceipt(receipt,
                            "application-" + id, 31L, previewId, "test action"));
                });
    }

    /** Controlled route input, with a complete current reference; no native publishing is simulated. */
    private static InstallationMaterial mappingMaterial(JdbcTemplate jdbc, long app, long installation, long mapping,
            String sourceAppCode, String resourceCode, String originDomain) {
        long bundle = jdbc.queryForObject("select bundle_id from metadata_release_installation where app_id=? and id=?", Long.class, app, installation);
        long tenant = jdbc.queryForObject("select operation_tenant_id from metadata_release_installation where app_id=? and id=?", Long.class, app, installation);
        var json = new PortableArtifactJson();
        var key = new ArtifactKey("REPORT_VERSION", "APP", sourceAppCode, null, resourceCode);
        var ref = new ArtifactRef(key, originDomain, "1", json.artifactDigest(key, originDomain, "1", 1,
                "{}", List.of(), List.of(), List.of(), List.of()));
        var artifact = new PortableArtifact(ref, 1, "{}", List.of(), List.of(), List.of(), List.of());
        var actor = new ReleaseActor(PrincipalType.SYS_USER, 31L, "test:route-fixture");
        var material = InstallationMaterial.create(30000 + mapping, app, tenant, installation, 1, artifact,
                new NativeMetadataOwner(MetadataScope.APP, app, null), Map.of(), Map.of(), Map.of(), actor, actor, Instant.now());
        jdbc.update("""
                insert into metadata_release_artifact(id,app_id,bundle_id,resource_type,metadata_scope,source_app_code,
                    resource_code,origin_domain,source_version,portable_digest,schema_version,payload_json,created_at)
                values(?,?,?,'REPORT_VERSION','APP',?,?,?,'1',?,1,'{}',now())
                """, 40000 + mapping, app, bundle, sourceAppCode, resourceCode, originDomain, ref.portableDigest());
        jdbc.update("""
                insert into metadata_installation_material(id,app_id,operation_tenant_id,installation_id,plan_revision,bundle_id,
                    artifact_id,artifact_digest,source_metadata_scope,owner_scope,owner_app_id,preparation_mode,material_digest,
                    dependency_digest,binding_digest,files_digest,material_json,requested_by_type,requested_by_id,
                    requested_execution_reference,executor_type,executor_id,execution_reference,created_at)
                values(?,?,?,?,1,?,? ,?,'APP','APP',?,'NATIVE_CANDIDATE',?,?,?,?,?::jsonb,'SYS_USER',31,
                    'test:route-fixture','SYS_USER',31,'test:route-fixture',?)
                """, material.id(), app, tenant, installation, bundle, 40000 + mapping, ref.portableDigest(), app,
                material.materialDigest(), json.digestValue(Map.of()), material.bindingDigest(), material.filesDigest(),
                new InstallationMaterialJson().write(material), java.sql.Timestamp.from(material.createdAt()));
        return material;
    }

    static void publishedReport(JdbcTemplate jdbc, long app, long version) {
        long definition = version + 40000;
        jdbc.update("""
                insert into report_definition(id,app_id,code,name,created_by,updated_by,created_at,updated_at)
                values(?,?,?,'Sample',31,31,now(),now())
                """, definition, app, "report-" + version);
        jdbc.update("""
                insert into report_version(id,app_id,report_definition_id,revision_no,status,schema_version,
                    definition_json,compiled_plan_json,definition_content_digest,compiled_plan_digest,
                    created_by,updated_by,published_by,created_at,updated_at,published_at)
                values(?,?,?,1,'PUBLISHED',1,'{}','{}',repeat('a',64),repeat('a',64),31,31,31,now(),now(),now())
                """, version, app, definition);
    }
}
