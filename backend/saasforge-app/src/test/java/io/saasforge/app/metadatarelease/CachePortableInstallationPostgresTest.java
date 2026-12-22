package io.saasforge.app.metadatarelease;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.CachePolicyMetadataContributor;
import io.saasforge.cache.adapter.metadata.CachePolicyMetadataSchema;
import io.saasforge.cache.application.CachePolicyInstallationService;
import io.saasforge.cache.application.CachePolicyManagementService;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyMutation;
import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.cache.port.CachePolicyRepository;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparationState;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Actual application assembly, fresh IAM, immutable material and owned DB selection. Portable input models a separate source environment. */
class CachePortableInstallationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired CachePolicyInstallationService cacheInstallations;
    @Autowired CachePolicyManagementService cacheEditor;
    @Autowired CachePolicyMetadataSchema cacheSchema;
    @Autowired CachePolicyRepository cacheRepository;
    @Autowired CacheSceneRegistry cacheScenes;
    @Autowired ObjectMapper mapper;
    @Autowired Clock clock;
    private final PortableArtifactJson portable = new PortableArtifactJson();

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void realCacheProtocolPublishesAndRestoresAcrossAppsWithoutChangingTheAuthoredDraft(long app) {
        var caller = access(app);
        var contributor = new CachePolicyMetadataContributor(cacheInstallations, cacheSchema, installationMaterials, portable, mapper, clock, cacheRepository);
        String scene = "metadata-version-content";
        var defaultPolicy = cacheScenes.require(scene).defaultPolicy();
        var imported = new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(7), defaultPolicy.redisTtl(), Duration.ZERO,
                500, 1000000, 10000, false);
        for (boolean authored : List.of(false, true)) {
            jdbc.execute("truncate metadata_installation_selection_action, metadata_publication_action, metadata_publication_head, cache_policy, cache_policy_scope_revision, metadata_resource_revision, metadata_resource_head cascade");
            Long draftId = null;
            Long initialId = null;
            if (authored) {
                var first = transactions.execute(status -> cacheEditor.save(caller.securityContext(), new CachePolicyMutation(MetadataScope.APP, scene, defaultPolicy, 0)));
                initialId = first.metadataRevisionId();
                var published = transactions.execute(status -> cacheEditor.publish(caller.securityContext(), MetadataScope.APP, scene, first.metadataRevisionId(), first.metadataRevisionId().toString()));
                var next = transactions.execute(status -> cacheEditor.save(caller.securityContext(), new CachePolicyMutation(MetadataScope.APP, scene, defaultPolicy, published.policyVersion())));
                draftId = next.metadataRevisionId();
                assertThat(contributor.export(caller, new ExportRequest(new ArtifactKey("CACHE_POLICY", "APP", caller.appCode(), null, scene), initialId, "actual-source"))
                        .payloadJson()).isEqualTo(cacheSchema.snapshot(defaultPolicy).canonicalJson());
            }
            var artifact = artifact(app, scene, imported);
            long installation = register(app, artifact);
            var material = InstallationMaterial.create(IdWorker.getId(), app, 1L, installation, 1, artifact,
                    new NativeMetadataOwner(MetadataScope.APP, app, null), Map.of(), Map.of(), Map.of(), caller.actor(), caller.actor(), Instant.now());
            long beforeHistory = jdbc.queryForObject("select count(*) from metadata_resource_revision", Long.class);
            var prepared = contributor.prepare(new InstallScope(caller, installation, 1, caller.actor()), new InstallInput(material, Optional.empty()));
            assertThat(prepared.state(Instant.now())).isEqualTo(PreparationState.READY);
            assertThat(prepared.candidate()).isNull();
            assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision", Long.class)).isEqualTo(beforeHistory);
            transactions.executeWithoutResult(status -> {
                installationMaterials.create(material, prepared.mode());
                installationMaterials.recordPreparation(prepared, caller.actor(), Instant.now());
            });
            var plan = contributor.preview(caller, installation, prepared, Map.of());
            assertThat(plan.action()).isEqualTo(authored ? Action.REPLACE : Action.PUBLISH);
            var applied = transactions.execute(status -> contributor.apply(caller, installation, plan, contributor.lockHead(caller, plan), Map.of()));
            assertThat(applied.nativeVersion().versionId()).isPositive();
            assertThat(cacheRepository.findApp(app, scene).orElseThrow().policy()).isEqualTo(imported);
            assertThat(cacheRepository.findPublication(CachePolicyScope.app(app), scene).orElseThrow().draftRevisionId()).isEqualTo(draftId);
            var applyView = new ApplicationView(Operation.APPLY, Map.of(plan.source(), plan), Map.of(),
                    Map.of(plan.source(), applied.nativeVersion()), Map.of(plan.key(), contributor.inspectHead(caller, plan)));
            assertThat(contributor.validateFinalState(caller, applyView).valid()).isTrue();
            if (authored) {
                var oldSnapshot = cacheSchema.snapshot(defaultPolicy);
                var wrongSelection = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion(plan.source(), plan.key(),
                        applied.nativeVersion().resourceId(), initialId, new io.saasforge.metadata.installation.NativeMetadataRevision.StateDigest(oldSnapshot.digest()),
                        oldSnapshot.digest(), plan.dependenciesDigest(), null);
                assertThat(contributor.validateFinalState(caller, new ApplicationView(Operation.APPLY, Map.of(plan.source(), plan), Map.of(),
                        Map.of(plan.source(), wrongSelection), applyView.heads())).valid()).isFalse();
            }
            var restore = contributor.previewRevert(caller, applied, applied.after(), Map.of(), java.util.Map.of());
            contributor.revalidateRevert(caller, installation, restore, java.util.Map.of());
            var restored = transactions.execute(status -> contributor.revert(caller, installation, restore, contributor.lockRevertHead(caller, restore), Map.of()));
            assertThat(((ExistingHead) restored.after()).stateDigest()).isEqualTo(((ExistingHead) restore.restoreTarget()).stateDigest());
            assertThat(cacheRepository.findPublication(CachePolicyScope.app(app), scene).orElseThrow().publishedRevisionId()).isEqualTo(initialId);
            assertThat(cacheRepository.findPublication(CachePolicyScope.app(app), scene).orElseThrow().draftRevisionId()).isEqualTo(draftId);
            assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision", Long.class)).isEqualTo(beforeHistory + 1);
            assertThat(contributor.validateFinalState(caller, new ApplicationView(Operation.REVERT, Map.of(), Map.of(plan.source(), restore),
                    Map.of(plan.source(), restored.nativeVersion()), Map.of(plan.key(), contributor.inspectHead(caller, plan)))).valid()).isTrue();
            assertThatThrownBy(() -> contributor.revalidate(access(app == 1 ? 2 : 1), installation, plan)).isInstanceOf(RuntimeException.class);
            jdbc.update("update sys_user set status='DISABLED',updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:CachePortableInstallationPostgresTest',updated_at=now(),version_no=version_no+1 where id=1 and status<>'DISABLED'");
            try { assertThatThrownBy(() -> contributor.revalidate(caller, installation, plan)).isInstanceOf(RuntimeException.class); }
            finally { jdbc.update("update sys_user set status='ACTIVE',updated_by_type='SYSTEM',updated_by_id=null,updated_execution_reference='test:CachePortableInstallationPostgresTest',updated_at=now(),version_no=version_no+1 where id=1 and status<>'ACTIVE'"); }
        }
    }

    private PortableArtifact artifact(long app, String scene, CachePolicy policy) {
        var key = new ArtifactKey("CACHE_POLICY", "APP", access(app).appCode(), null, scene);
        var contract = cacheInstallations.sceneContract(scene);
        var capabilities = List.of(new CapabilityRequirement("CACHE_SCENE", scene, contract.get("codecVersion").toString(), portable.digestValue(contract)));
        String body = cacheSchema.snapshot(policy).canonicalJson();
        var digest = portable.artifactDigest(key, "cache-protocol-fixture", "37", 1, body, List.of(), List.of(), capabilities, List.of());
        return new PortableArtifact(new ArtifactRef(key, "cache-protocol-fixture", "37", digest), 1, body, List.of(), List.of(), capabilities, List.of());
    }
    private long register(long app, PortableArtifact artifact) {
        long proposedBundleId = IdWorker.getId();
        long installation = IdWorker.getId();
        String origin = portable.digestValue(List.of(artifact.ref()));
        var body = Map.of("schemaVersion", 2, "originBundleKey", origin, "roots", List.of(artifact.ref()), "artifacts", List.of(artifact));
        String digest = portable.digestValue(body);
        jdbc.update("""
                insert into metadata_release_bundle(id,app_id,schema_version,origin_bundle_key,bundle_digest,root_count,artifact_count,
                    payload_json,source_actor_type,source_actor_id,created_at) values(?,?,2,?,?,1,1,?::jsonb,'SYS_USER',1,now())
                on conflict(app_id,bundle_digest) do nothing
                """, proposedBundleId, app, origin, digest, portable.canonicalJson(body));
        long bundleId = jdbc.queryForObject("select id from metadata_release_bundle where app_id=? and bundle_digest=?", Long.class, app, digest);
        jdbc.update("""
                insert into metadata_release_installation(id,app_id,bundle_id,binding_set_digest,request_key,content_digest,state,plan_revision,
                    requested_by_type,requested_by_id,created_at,updated_at,version_no,operation_tenant_id)
                values(?,?,?,?,?,?,'INSTALLING',1,'SYS_USER',1,now(),now(),0,1)
                """, installation, app, bundleId, portable.digestValue(List.of()), "cache-" + installation, digest);
        jdbc.update("""
                insert into metadata_release_artifact(id,app_id,bundle_id,resource_type,metadata_scope,source_app_code,resource_code,
                    origin_domain,source_version,portable_digest,schema_version,payload_json,created_at)
                values(?,?,?,'CACHE_POLICY','APP',?,?,?,'37',?,1,?::jsonb,now())
                on conflict do nothing
                """, IdWorker.getId(), app, bundleId, artifact.ref().key().appCode(), artifact.ref().key().resourceCode(), artifact.ref().originDomain(),
                artifact.ref().portableDigest(), artifact.payloadJson());
        return installation;
    }
}
