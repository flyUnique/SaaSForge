package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.agent.core.skill.AgentSkillCapabilityDependency;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.port.metadata.AgentActiveVersionReference;
import io.saasforge.agent.port.metadata.AgentPlannedVersionWithdrawal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Import;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real native persistence/actions and owner authorization; deployment ports use bounded in-process fixtures. */
@ImportAutoConfiguration({io.saasforge.agent.autoconfigure.AgentCapabilityInstallationAutoConfiguration.class,
        io.saasforge.agent.autoconfigure.AgentSkillInstallationAutoConfiguration.class,
        io.saasforge.agent.autoconfigure.AgentReleaseInstallationAutoConfiguration.class,
        io.saasforge.agent.autoconfigure.AgentPolicyInstallationAutoConfiguration.class})
@Import({AgentCapabilityOwnedApplicationPostgresTest.ResourceFixture.class, AgentSkillOwnedApplicationPostgresTest.ResourceFixture.class,
        AgentReleaseOwnedApplicationPostgresTest.ResourceFixture.class})
class AgentPlannedGraphRestorationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired AgentCapabilityInstallationService capabilities;
    @Autowired AgentSkillInstallationService skills;
    @Autowired AgentReleaseInstallationService releases;
    @Autowired io.saasforge.agent.application.policy.AgentPolicyInstallationService policies;
    @Autowired io.saasforge.agent.port.metadata.AgentCapabilityRepository capabilityRows;


    static Stream<Arguments> cases() {
        return Stream.of(new NativeMetadataOwner(MetadataScope.APP, 1L, null), new NativeMetadataOwner(MetadataScope.TENANT, 1L, 1L),
                new NativeMetadataOwner(MetadataScope.APP, 2L, null), new NativeMetadataOwner(MetadataScope.TENANT, 2L, 1L))
                .flatMap(owner -> Stream.of(Arguments.of(owner, false), Arguments.of(owner, true)));
    }
    @ParameterizedTest @MethodSource("cases")
    void plansAndRestoresTheExactCapabilitySkillReleaseGraphAtomically(NativeMetadataOwner owner, boolean replacement) {
        var original = context(owner.appId());
        var capDefinition = AgentCapabilityOwnedApplicationPostgresTest.definition();
        String skillCode = "portable_skill_" + IdWorker.getId();
        var releaseBase = AgentReleaseOwnedApplicationPostgresTest.definition();
        if (replacement) {
            var beforeCap = capabilities.prepare(original, owner, reference(IdWorker.getId()), capDefinition, access(original.appId()).requireExecutionFence());
            var cap = transactions.execute(status -> capabilities.publish(original, beforeCap, capabilities.inspect(original, owner, capDefinition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
            var beforeSkill = skills.prepare(original, owner, reference(IdWorker.getId()), skill(skillCode, cap.version().id(), cap.version().ref()), access(original.appId()).requireExecutionFence());
            var skill = transactions.execute(status -> skills.publish(original, beforeSkill, skills.inspect(original, owner, skillCode), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
            var beforeRelease = releases.prepare(original, owner, reference(IdWorker.getId()), release(releaseBase, skillCode, cap.version(), skill.release()), access(original.appId()).requireExecutionFence());
            transactions.executeWithoutResult(status -> releases.publish(original, beforeRelease, releases.inspect(original, owner, releaseBase.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        }
        long installation = IdWorker.getId();
        var capPrepared = capabilities.prepare(original, owner, reference(installation), capDefinition, access(original.appId()).requireExecutionFence());
        var cap = transactions.execute(status -> capabilities.publish(original, capPrepared, capabilities.inspect(original, owner, capDefinition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var skillPrepared = skills.prepare(original, owner, reference(installation), skill(skillCode, cap.version().id(), cap.version().ref()), access(original.appId()).requireExecutionFence());
        var skill = transactions.execute(status -> skills.publish(original, skillPrepared, skills.inspect(original, owner, skillCode), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var releasePrepared = releases.prepare(original, owner, reference(installation), release(releaseBase, skillCode, cap.version(), skill.release()), access(original.appId()).requireExecutionFence());
        var release = transactions.execute(status -> releases.publish(original, releasePrepared, releases.inspect(original, owner, releaseBase.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var capDesired = capabilities.installationBeforeProjection(original, capPrepared, cap.version().id());
        var skillDesired = skills.installationBeforeProjection(original, skillPrepared, skill.release().id());
        var releaseDesired = releases.installationBeforeProjection(original, releasePrepared, release.release().id());
        var planned = List.of(proof(owner, "AGENT_CAPABILITY", capDefinition.code(), cap.version().id(), capPrepared.reference(), AgentCapabilityInstallationService.digest(cap.after())),
                proof(owner, "AGENT_SKILL_RELEASE", skillCode, skill.release().id(), skillPrepared.reference(), AgentSkillInstallationService.digest(skill.after())),
                proof(owner, "AGENT_RELEASE", releaseBase.code(), release.release().id(), releasePrepared.reference(), AgentReleaseInstallationService.digest(release.after())));
        assertThatThrownBy(() -> capabilities.validateRestoration(original, capPrepared, cap.version().id(), cap.after(), capDesired))
                .hasMessage("AGENT_NATIVE_RESTORATION_REFERENCED");
        assertThatThrownBy(() -> skills.validateRestoration(original, skillPrepared, skill.release().id(), skill.after(), skillDesired))
                .hasMessage("AGENT_NATIVE_RESTORATION_REFERENCED");
        capabilities.validatePlannedRestoration(original, capPrepared, cap.version().id(), cap.after(), capDesired, planned);
        skills.validatePlannedRestoration(original, skillPrepared, skill.release().id(), skill.after(), skillDesired, planned);
        // Omitting either exact consumer is not permission to ignore it.
        assertThatThrownBy(() -> capabilities.validatePlannedRestoration(original, capPrepared, cap.version().id(), cap.after(), capDesired, List.of(planned.get(1))))
                .hasMessage("AGENT_NATIVE_RESTORATION_REFERENCED");
        var forgedRelease = proof(owner, "AGENT_RELEASE", releaseBase.code(), release.release().id(), reference(IdWorker.getId()), AgentReleaseInstallationService.digest(release.after()));
        assertThatThrownBy(() -> skills.validatePlannedRestoration(original, skillPrepared, skill.release().id(), skill.after(), skillDesired, List.of(forgedRelease)))
                .hasMessage("AGENT_NATIVE_RESTORATION_REFERENCED");
        var releaseRestore = releases.prepareRestoration(original, releasePrepared, release.release().id(), release.after(), releaseDesired, access(original.appId()).requireExecutionFence());
        Runnable restore = () -> transactions.executeWithoutResult(status -> {
            releases.restore(original, releasePrepared, release.release().id(), release.after(), releaseRestore);
            var skillResources = skillDesired == null ? null : skills.lockResources(original, owner, skillDesired.content());
            skills.restore(original, skillPrepared, skill.release().id(), skill.after(),
                    skills.resumeRestoration(original, skillPrepared, skill.release().id(), skill.after(), skillDesired, skillResources));
            var capResources = capDesired == null ? null : capabilities.lockResources(original, owner, capDesired.declaration());
            capabilities.restore(original, capPrepared, cap.version().id(), cap.after(),
                    capabilities.resumeRestoration(original, capPrepared, cap.version().id(), cap.after(), capDesired, capResources));
        });
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> { restore.run(); throw new IllegalStateException("INJECTED_GRAPH_FAILURE"); }))
                .hasMessage("INJECTED_GRAPH_FAILURE");
        assertThat(capabilities.inspect(original, owner, capDefinition.code())).isEqualTo(cap.after());
        assertThat(skills.inspect(original, owner, skillCode)).isEqualTo(skill.after());
        assertThat(releases.inspect(original, owner, releaseBase.code())).isEqualTo(release.after());
        restore.run();
        assertThat(capabilities.projection(capabilities.inspect(original, owner, capDefinition.code()))).isEqualTo(capDesired);
        assertThat(skills.projection(skills.inspect(original, owner, skillCode))).isEqualTo(skillDesired);
        assertThat(releases.projection(releases.inspect(original, owner, releaseBase.code()))).isEqualTo(releaseDesired);
        if (replacement) {
            assertThat(capabilities.inspect(original, owner, capDefinition.code()).selected().ref().capabilityVersion()).isEqualTo(3);
            assertThat(skills.inspect(original, owner, skillCode).selected().releaseNo()).isEqualTo(3);
            assertThat(releases.inspect(original, owner, releaseBase.code()).selected().releaseNo()).isEqualTo(3);
        }
        assertThatThrownBy(() -> capabilities.validatePlannedRestoration(original, capPrepared, cap.version().id(), cap.after(), capDesired, planned))
                .isInstanceOf(RuntimeException.class);
    }
    static Stream<NativeMetadataOwner> owners() {
        return Stream.of(new NativeMetadataOwner(MetadataScope.APP, 1L, null), new NativeMetadataOwner(MetadataScope.TENANT, 1L, 1L),
                new NativeMetadataOwner(MetadataScope.APP, 2L, null), new NativeMetadataOwner(MetadataScope.TENANT, 2L, 1L));
    }
    @ParameterizedTest @MethodSource("owners")
    void anActiveGovernancePolicyCannotBeIgnoredByPackagePlanning(NativeMetadataOwner owner) {
        var original = context(owner.appId()); var definition = AgentCapabilityOwnedApplicationPostgresTest.definition();
        var prepared = capabilities.prepare(original, owner, reference(IdWorker.getId()), definition, access(original.appId()).requireExecutionFence());
        var cap = transactions.execute(status -> capabilities.publish(original, prepared, capabilities.inspect(original, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var policyBody = new io.saasforge.agent.core.policy.AgentPolicyContent(false, 4, 8, 2, 300_000L, 64_000L, 8_000L, 524_288L,
                io.saasforge.agent.core.capability.AgentCapabilityRiskLevel.BUSINESS_MUTATION, io.saasforge.agent.core.approval.AgentApprovalMode.DUAL);
        var policy = new io.saasforge.agent.application.policy.AgentPolicyInstallationService.Definition(
                io.saasforge.agent.core.policy.AgentPolicyCodes.RUNTIME, io.saasforge.agent.core.policy.AgentPolicyTarget.forCapability(cap.version().id()), policyBody);
        var policyPrepared = policies.prepare(original, owner, reference(IdWorker.getId()), policy);
        transactions.executeWithoutResult(status -> policies.publish(original, policyPrepared, policies.inspect(original, owner, policy)));
        var actual = capabilityRows.activeVersionReferences(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId()), cap.version().id());
        assertThat(actual).singleElement().satisfies(consumer -> {
            assertThat(consumer.resourceType()).isEqualTo("AGENT_POLICY");
            assertThat(consumer.key().owner()).isEqualTo(owner);
        });
        var planned = proof(owner, "AGENT_CAPABILITY", definition.code(), cap.version().id(), prepared.reference(), AgentCapabilityInstallationService.digest(cap.after()));
        assertThatThrownBy(() -> capabilities.validatePlannedRestoration(original, prepared, cap.version().id(), cap.after(), null, List.of(planned)))
                .hasMessage("AGENT_NATIVE_RESTORATION_REFERENCED");
        assertThat(capabilities.inspect(original, owner, definition.code())).isEqualTo(cap.after());
    }

    private static AgentSkillInstallationService.Definition skill(String code, Long capId, io.saasforge.agent.core.capability.AgentCapabilityRef capRef) {
        return new AgentSkillInstallationService.Definition(code, "Graph skill", "Native graph", AgentSkillOwnedApplicationPostgresTest.content(), List.of(),
                List.of(new AgentSkillCapabilityDependency(capId, capRef)));
    }
    private static AgentReleaseInstallationService.Definition release(AgentReleaseInstallationService.Definition base, String skillCode,
            io.saasforge.agent.core.capability.AgentCapabilityVersion cap, io.saasforge.agent.core.skill.AgentSkillRelease skill) {
        return new AgentReleaseInstallationService.Definition(base.code(), base.name(), base.description(), base.content(),
                List.of(new AgentReleaseCapabilityBinding(cap.id(), cap.ref(), cap.riskLevel(), cap.minimumApprovalMode())),
                List.of(new AgentReleaseSkillBinding(skill.id(), new AgentSkillRef(skillCode, skill.releaseNo()), skill.contentHash())));
    }
    private static AgentPlannedVersionWithdrawal proof(NativeMetadataOwner owner, String type, String code, Long version,
            NativeInstallationReference reference, String state) {
        return new AgentPlannedVersionWithdrawal(new AgentActiveVersionReference(type, owner.appId(), owner.tenantId(), code, version), reference,
                new NativeMetadataRevision.StateDigest(state));
    }
    private static NativeInstallationReference reference(Long installation) {
        return new NativeInstallationReference(installation, 1, AgentCapabilityInstallationService.digest(IdWorker.getId()));
    }
}
