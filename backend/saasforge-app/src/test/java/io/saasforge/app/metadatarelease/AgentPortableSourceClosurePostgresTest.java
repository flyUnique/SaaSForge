package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.agent.core.skill.AgentSkillCapabilityDependency;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.AgentReleasePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.AgentReleasePortableContent;
import io.saasforge.app.metadatarelease.adapter.AgentSkillPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.AgentSkillPortableContent;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Import;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Uses real native publication and source readers; controlled ports do not claim external provider acceptance. */
@ImportAutoConfiguration({io.saasforge.agent.autoconfigure.AgentReleaseInstallationAutoConfiguration.class,
        io.saasforge.agent.autoconfigure.AgentSkillInstallationAutoConfiguration.class,
        io.saasforge.agent.autoconfigure.AgentCapabilityInstallationAutoConfiguration.class})
@Import({AgentReleaseOwnedApplicationPostgresTest.ResourceFixture.class,
        AgentSkillOwnedApplicationPostgresTest.ResourceFixture.class,
        AgentCapabilityOwnedApplicationPostgresTest.ResourceFixture.class})
class AgentPortableSourceClosurePostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired AgentReleaseInstallationService releases;
    @Autowired AgentSkillInstallationService skills;
    @Autowired AgentCapabilityInstallationService capabilities;
    @Autowired AgentCapabilityRepository capabilityRows;
    @Autowired AgentSkillReleaseRepository skillRows;
    @Autowired AgentMcpConnectionRepository connections;
    @Autowired IamAuthenticationService authentication;
    @Autowired IamPermissionBindingCatalog permissionCatalog;
    @Autowired MetadataOwnerAuthorizationPort authority;
    @Autowired AgentModelProfileCompatibilityPort modelCompatibility;

    static Stream<NativeMetadataOwner> owners() {
        return Stream.of(new NativeMetadataOwner(MetadataScope.APP, 1L, null), new NativeMetadataOwner(MetadataScope.TENANT, 1L, 1L),
                new NativeMetadataOwner(MetadataScope.APP, 2L, null), new NativeMetadataOwner(MetadataScope.TENANT, 2L, 1L));
    }
    @ParameterizedTest @MethodSource("owners")
    void exportsTheActualCrossFamilyClosureAndPreservesExactAppDependencyOwners(NativeMetadataOwner owner) {
        var caller = context(owner.appId());
        var appOwner = new NativeMetadataOwner(MetadataScope.APP, owner.appId(), null);
        var capability = AgentCapabilityOwnedApplicationPostgresTest.definition();
        var capPrepared = capabilities.prepare(caller, appOwner, reference(), capability, access(caller.appId()).requireExecutionFence());
        var cap = transactions.execute(status -> capabilities.publish(caller, capPrepared, capabilities.inspect(caller, appOwner, capability.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var skillDefinition = new AgentSkillInstallationService.Definition("portable_" + java.util.UUID.randomUUID().toString().replace("-", ""),
                "Complete skill", "Closure fixture", AgentSkillOwnedApplicationPostgresTest.content(), List.of(),
                List.of(new AgentSkillCapabilityDependency(cap.version().id(), cap.version().ref())));
        var skillPrepared = skills.prepare(caller, owner, reference(), skillDefinition, access(caller.appId()).requireExecutionFence());
        var skill = transactions.execute(status -> skills.publish(caller, skillPrepared, skills.inspect(caller, owner, skillPrepared.definition().code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var base = AgentReleaseOwnedApplicationPostgresTest.definition();
        var release = new AgentReleaseInstallationService.Definition(base.code(), base.name(), base.description(), base.content(),
                List.of(new AgentReleaseCapabilityBinding(cap.version().id(), cap.version().ref(), cap.version().riskLevel(), cap.version().minimumApprovalMode())),
                List.of(new AgentReleaseSkillBinding(skill.release().id(), new AgentSkillRef(skillPrepared.definition().code(), skill.release().releaseNo()), skill.release().contentHash())));
        var releasePrepared = releases.prepare(caller, owner, reference(), release, access(caller.appId()).requireExecutionFence());
        var root = transactions.execute(status -> releases.publish(caller, releasePrepared, releases.inspect(caller, owner, release.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var json = new PortableArtifactJson();
        var capExporter = new AgentCapabilityPortableArtifactExporter(capabilities, authentication, capabilityRows, permissionCatalog, connections, json);
        var skillExporter = new AgentSkillPortableArtifactExporter(skills, skillRows, capabilityRows, capExporter, authentication, permissionCatalog, connections, authority, json);
        var profiles = mock(io.saasforge.ai.port.AiModelProfileRegistry.class);
        when(profiles.resolve(owner.appId(), "planner-safe")).thenReturn(new io.saasforge.ai.core.AiModelProfile("planner-safe", "controlled", "model", 4096, 1024));
        var exporter = new AgentReleasePortableArtifactExporter(releases, capabilityRows, skillRows, skillExporter, capExporter,
                authentication, profiles, modelCompatibility,
                mock(io.saasforge.app.metadatarelease.adapter.AgentReleaseAvatarSourcePort.class), json);
        var access = access(owner.appId());
        var key = new ArtifactKey("AGENT_RELEASE", owner.scope().name(), access.appCode(), owner.tenantId() == null ? null : "admin", release.code());
        var artifact = exporter.export(access, new ExportRequest(key, root.release().id(), "controlled-source"));
        var body = AgentReleasePortableContent.decode(artifact.payloadJson());
        assertThat(body.capabilities()).hasSize(1);
        assertThat(body.skills()).hasSize(1);
        var skillArtifact = skillExporter.exportDependency(access, body.skills().getFirst());
        var skillBody = AgentSkillPortableContent.decode(skillArtifact.payloadJson());
        assertThat(skillBody.capabilities()).containsExactly(body.capabilities().getFirst().reference());
        var capArtifact = capExporter.exportDependency(access, body.capabilities().getFirst().reference());
        assertThat(capArtifact.ref().key().metadataScope()).isEqualTo("APP");
        assertThat(capArtifact.ref().key().appCode()).isEqualTo(access.appCode());
        assertThat(artifact.dependencies()).containsExactlyInAnyOrder(body.skills().getFirst(), capArtifact.ref());
        assertThat(artifact.environmentRequirements()).anySatisfy(requirement ->
                assertThat(requirement.logicalKey()).isEqualTo(ArtifactBindingKeys.logicalKey(artifact.ref(), "agent.release.model")));
        long other = owner.appId() == 1L ? 2L : 1L;
        assertThatThrownBy(() -> exporter.export(access(other), new ExportRequest(key, root.release().id(), "controlled-source")))
                .isInstanceOf(RuntimeException.class);
    }
    private static NativeInstallationReference reference() {
        return new NativeInstallationReference(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(), 1, "a".repeat(64));
    }
}
