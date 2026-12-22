package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentReleaseResourcePort;
import io.saasforge.app.agent.file.AgentReleaseAvatarPublicationAdapter;
import io.saasforge.app.metadatarelease.adapter.AgentReleaseMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.AgentReleasePortableContent;
import io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
import io.saasforge.metadatarelease.core.ReleaseAttachmentService;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.metadatarelease.port.ReleasePromotionRepository;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Actual migrated native history, target File authorization and bindings; controlled model deployment and portable ingress. */
@ImportAutoConfiguration({io.saasforge.agent.autoconfigure.AgentReleaseInstallationAutoConfiguration.class,
        io.saasforge.app.agent.file.AgentReleaseAvatarPublicationConfiguration.class})
@Import(AgentReleaseAvatarNativePostgresTest.ModelDeployment.class)
class AgentReleaseAvatarNativePostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired AgentReleaseInstallationService service;
    @Autowired java.time.Clock clock;
    @Autowired io.saasforge.iam.application.IamAuthenticationService authentication;
    @Autowired io.saasforge.iam.port.IamAppRepository apps;
    @Autowired ReleaseAttachmentService attachments;
    @Autowired ReleasePromotionRepository receptions;
    @Autowired io.saasforge.file.application.FileApplicationService files;
    @MockitoSpyBean AgentReleaseAvatarPublicationAdapter publications;
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final Map<String, byte[]> objects = new HashMap<>();
    private static final byte[] IMAGE = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/l9sAAAAASUVORK5CYII=");
    static Stream<NativeMetadataOwner> owners() { return AgentReleaseOwnedApplicationPostgresTest.owners(); }
    @BeforeEach void objectStorage() {
        doAnswer(call -> {
            var request = call.getArgument(0, io.saasforge.file.port.PutObjectRequest.class);
            try (var input = request.inputStream()) { objects.put(request.objectKey(), input.readAllBytes()); }
            return null;
        }).when(storage).putObject(any());
        when(storage.openObjectBounded(anyString(), anyInt())).thenAnswer(call -> new java.io.ByteArrayInputStream(objects.get(call.getArgument(0, String.class))));
    }
    @ParameterizedTest @MethodSource("owners")
    void exactTargetAvatarPublishesAndRestoresThePreviousFileAsANewNativeVersion(NativeMetadataOwner owner) throws Exception {
        String code = "avatar_" + com.baomidou.mybatisplus.core.toolkit.IdWorker.getId();
        var first = material(owner, code, "First"); var firstReady = readiness(first);
        var firstPlan = first.contributor().preview(access(owner.appId()), first.material().installationId(), firstReady, Map.of());
        assertThat(firstPlan.findings()).isEmpty();
        var firstApplied = transactions.execute(status -> first.contributor().apply(access(owner.appId()), first.material().installationId(), firstPlan,
                first.contributor().lockHead(access(owner.appId()), firstPlan), Map.of()));
        long firstId = firstApplied.nativeVersion().versionId();
        var root = service.export(context(owner.appId()), owner, code, firstId).root();
        var firstFile = first.material().files().get("agent.release.avatar");
        var expected = new io.saasforge.file.application.ExpectedFileBinding("AGENT_DEFINITION", root.id().toString(), "AVATAR");
        var source = files.describeOwnedContentSource(context(owner.appId()), firstFile.fileId(), expected);
        assertThat(source.command().ownerTenantId()).isEqualTo(firstFile.tenantId());
        assertThat(source.command().context()).isEqualTo(context(owner.appId()));
        assertThatThrownBy(() -> files.describeOwnedContentSource(context(owner.appId() == 1 ? 2 : 1), firstFile.fileId(), expected))
                .isInstanceOf(RuntimeException.class);
        var second = material(owner, code, "Second"); var secondReady = readiness(second);
        var secondPlan = second.contributor().preview(access(owner.appId()), second.material().installationId(), secondReady, Map.of());
        assertThat(secondPlan.findings()).isEmpty();
        var applied = transactions.execute(status -> second.contributor().apply(access(owner.appId()), second.material().installationId(), secondPlan,
                second.contributor().lockHead(access(owner.appId()), secondPlan), Map.of()));
        assertThat(service.export(context(owner.appId()), owner, code, applied.nativeVersion().versionId()).release().content().conversationExperience().avatarFileId())
                .isEqualTo(second.material().files().get("agent.release.avatar").fileId()).isNotEqualTo(firstFile.fileId());
        var revert = second.contributor().previewRevert(access(owner.appId()), applied, second.contributor().inspectHead(access(owner.appId()), secondPlan), Map.of(), java.util.Map.of());
        assertThat(revert.findings()).isEmpty();
        var restored = transactions.execute(status -> second.contributor().revert(access(owner.appId()), second.material().installationId(), revert,
                second.contributor().lockRevertHead(access(owner.appId()), revert), Map.of()));
        var current = service.inspect(context(owner.appId()), owner, code);
        assertThat(current.selected().id()).isNotEqualTo(firstId).isNotEqualTo(applied.nativeVersion().versionId());
        assertThat(current.selected().content().conversationExperience().avatarFileId()).isEqualTo(firstFile.fileId());
        assertThat(current.selected().content().conversationExperience().prologue()).isEqualTo("First");
        assertThat(restored.after().key()).isEqualTo(revert.restoreTarget().key());
        assertThat(files.describeOwnedContentSource(context(owner.appId()), firstFile.fileId(), expected).metadata()).isEqualTo(source.metadata());
    }
    @Test void bindingFailureRollsBackNativeParentHistoryJournalAndFileBinding() throws Exception {
        var owner = new NativeMetadataOwner(MetadataScope.APP, 1L, null); var target = material(owner, "rollback_" + com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), "Rollback");
        var ready = readiness(target); var plan = target.contributor().preview(access(1), target.material().installationId(), ready, Map.of());
        long releasesBefore = jdbc.queryForObject("select count(*) from agent_release", Long.class);
        doAnswer(call -> { call.callRealMethod(); throw new IllegalStateException("NATIVE_FILE_BIND_FAILURE"); })
                .when(publications).bindPublished(any(), any(), any());
        assertThatThrownBy(() -> transactions.execute(status -> target.contributor().apply(access(1), target.material().installationId(), plan,
                target.contributor().lockHead(access(1), plan), Map.of()))).hasMessage("NATIVE_FILE_BIND_FAILURE");
        assertThat(jdbc.queryForObject("select count(*) from agent_release", Long.class)).isEqualTo(releasesBefore);
        assertThat(service.inspect(context(1), owner, target.material().artifact().ref().key().resourceCode()).root()).isNull();
        assertThat(jdbc.queryForObject("select count(*) from metadata_native_installation_action where resource_type='AGENT_RELEASE' and owner_app_id=1 and resource_code=?",
                Long.class, target.material().artifact().ref().key().resourceCode())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from file_binding where file_id=? and source_app_id=1 and biz_type='AGENT_DEFINITION'",
                Long.class, target.material().files().get("agent.release.avatar").fileId())).isZero();
    }
    @Test void changedFileMetadataInvalidatesReadinessWithoutObjectIoOrNativeWrites() throws Exception {
        var owner = new NativeMetadataOwner(MetadataScope.APP, 1L, null); var target = material(owner, "drift_" + com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), "Drift");
        var ready = readiness(target); var file = target.material().files().get("agent.release.avatar");
        jdbc.update("update file_asset set checksum_sha256=? where tenant_id=? and id=?", "e".repeat(64), file.tenantId(), file.fileId());
        org.mockito.Mockito.clearInvocations(storage);
        var scope = new InstallScope(access(1), target.material().installationId(), 1);
        assertThat(target.contributor().verify(scope, ready).valid()).isFalse();
        org.mockito.Mockito.verify(storage, org.mockito.Mockito.never()).openObjectBounded(anyString(), anyInt());
        assertThat(service.inspect(context(1), owner, target.material().artifact().ref().key().resourceCode()).root()).isNull();
    }
    private record Target(InstallationMaterial material, AgentReleaseMetadataContributor contributor) { }
    private PreparedArtifact readiness(Target target) {
        var scope = new InstallScope(access(target.material().appId()), target.material().installationId(), 1);
        var ready = target.contributor().prepare(scope, new InstallInput(target.material(), Optional.empty()));
        assertThat(ready.validation().valid()).as(ready.validation().toString()).isTrue();
        transactions.executeWithoutResult(status -> installationMaterials.recordPreparation(ready, access(target.material().appId()).actor(), clock.instant()));
        assertThat(target.contributor().verify(scope, ready).valid()).isTrue(); return ready;
    }
    private Target material(NativeMetadataOwner owner, String code, String prologue) throws Exception {
        var caller = access(owner.appId()); var mapper = io.saasforge.agent.core.crypto.AgentCanonicalJson.nativeMapper();
        var body = (tools.jackson.databind.node.ObjectNode) mapper.valueToTree(AgentReleaseOwnedApplicationPostgresTest.content());
        ((tools.jackson.databind.node.ObjectNode) body.get("conversationExperience")).put("avatarFileId", com.baomidou.mybatisplus.core.toolkit.IdWorker.getId()).put("prologue", prologue);
        var nativeDefinition = new AgentReleaseInstallationService.Definition(code, "Avatar Agent", "Description", mapper.treeToValue(body, AgentReleaseContent.class), List.of(), List.of());
        var portable = AgentReleasePortableContent.from(nativeDefinition, Map.of(), Map.of(), "agent.release.avatar");
        var descriptor = new PortableAttachment("agent.release.avatar", "AGENT_AVATAR", "avatar.png", "image/png", IMAGE.length, Sha256Digests.bytes(IMAGE));
        var key = new ArtifactKey("AGENT_RELEASE", owner.scope().name(), caller.appCode(), owner.tenantId() == null ? null : "admin", code);
        var requirements = new ArrayList<EnvironmentRequirement>();
        requirements.add(new EnvironmentRequirement("agent.release.model", "MODEL_PROFILE", json.canonicalJson(Map.of("schemaVersion", 1)), json.digestValue(Map.of("schemaVersion", 1))));
        if (owner.tenantId() != null) requirements.add(InstallationOwnerResolver.tenantRequirement(key));
        var qualified = ArtifactBindingKeys.qualifyRequirements(key, "avatar-ingress-fixture", "1", requirements);
        var payload = AgentReleasePortableContent.encode(portable);
        var digest = json.artifactDigest(key, "avatar-ingress-fixture", "1", 1, payload, List.of(), qualified, List.of(), List.of(descriptor));
        var artifact = new PortableArtifact(new ArtifactRef(key, "avatar-ingress-fixture", "1", digest), 1, payload, List.of(), qualified, List.of(), List.of(descriptor));
        var model = mock(EnvironmentBindingResolver.class); when(model.kind()).thenReturn(BindingValue.Kind.MODEL_PROFILE);
        doAnswer(invocation -> new ResolvedBinding(invocation.getArgument(2), "a".repeat(64), "b".repeat(64))).when(model).resolve(any(), any(), any());
        var tenants = new TenantBindingResolver(authentication, apps); var bindings = new LinkedHashMap<String, BindingSnapshot>();
        for (var requirement : qualified) {
            BindingValue value = requirement.kind().equals("TENANT") ? new BindingValue.Tenant(owner.tenantId())
                    : new BindingValue.CodeReference(BindingValue.Kind.MODEL_PROFILE, new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "planner-safe", "a".repeat(64));
            var binding = requirement.kind().equals("TENANT") ? tenants.resolve(new BindingScope(caller, owner, "metadata-release:binding:read"), requirement, value)
                    : model.resolve(new BindingScope(caller, owner, "metadata-release:binding:read"), requirement, value);
            bindings.put(requirement.logicalKey(), new BindingSnapshot(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), 1, requirement.logicalKey(), binding, json.digestValue(binding)));
        }
        String bundleKey = "avatar_" + com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(); var roots = List.of(artifact.ref()); var artifacts = List.of(artifact);
        var bundle = new ReleaseBundle(2, bundleKey, roots, artifacts, json.digestValue(Map.of("schemaVersion", 2, "originBundleKey", bundleKey, "roots", roots, "artifacts", artifacts)));
        var receipt = transactions.execute(status -> receptions.receive(caller, receptions.resolveOrigin(caller, artifact.ref().originDomain()), bundle, bundleKey, "Target avatar fixture"));
        attachments.receive(caller, receipt.installationId(), digest, descriptor.logicalKey(), new java.io.ByteArrayInputStream(IMAGE));
        var file = attachments.materialize(caller, receipt.installationId(), digest, descriptor.logicalKey(), owner);
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", caller.appId(), receipt.installationId());
        var material = InstallationMaterial.create(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), caller.appId(), caller.operationTenantId(), receipt.installationId(), 1,
                artifact, owner, Map.of(), bindings, Map.of(descriptor.logicalKey(), file), caller.actor(), caller.actor(), clock.instant());
        transactions.executeWithoutResult(status -> installationMaterials.create(material, MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL));
        var contributor = new AgentReleaseMetadataContributor(service, mock(io.saasforge.app.metadatarelease.adapter.AgentReleasePortableArtifactExporter.class),
                mock(io.saasforge.agent.application.capability.AgentCapabilityInstallationService.class), mock(io.saasforge.agent.application.skill.AgentSkillInstallationService.class),
                tenants, List.of(model), installationMaterials, json, clock);
        return new Target(material, contributor);
    }
    @TestConfiguration(proxyBeanMethods = false) static class ModelDeployment {
        @Bean AgentModelProfileCompatibilityPort modelCompatibility() { return new AgentReleaseOwnedApplicationPostgresTest.ResourceFixture().fixtureModelCompatibility(); }
        @Bean io.saasforge.agent.core.definition.AgentReleaseValidator releaseValidator(io.saasforge.agent.core.policy.PlatformHardPolicy policy) {
            return new AgentReleaseOwnedApplicationPostgresTest.ResourceFixture().fixtureReleaseValidator(policy);
        }
        @Bean AgentReleaseResourcePort modelDeployment() { return new AgentReleaseOwnedApplicationPostgresTest.ResourceFixture().resources(); }
    }
}
