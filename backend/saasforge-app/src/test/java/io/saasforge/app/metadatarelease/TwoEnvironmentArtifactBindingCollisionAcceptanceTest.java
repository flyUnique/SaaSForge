package io.saasforge.app.metadatarelease;


import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.capability.AgentCapabilityPublicationService;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.policy.AgentPolicyManagementService;
import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.query.AgentGovernanceQueries;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProviderRouteCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishTemplateCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxConfigActor;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/** Ordinary source and target services supply every native version; actual candidates bind each portable artifact. */
@Testcontainers
class TwoEnvironmentArtifactBindingCollisionAcceptanceTest {
    @Container final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");
    private static final String SNAPSHOT = "{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"PYTHON\"}";

    @Test void capabilityAndReleasePoliciesHaveIndependentTargetBindingsInOneBundleInTwoApps() {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET)) {
            for (int appIndex : List.of(0, 1)) {
                long sourceApp = appIndex == 0 ? fixture.source.appId : fixture.source.otherAppId;
                long targetApp = appIndex == 0 ? fixture.target.appId : fixture.target.otherAppId;
                String releaseCode = "policy_binding_release";
                var sourceTargets = ordinaryAgentTargets(fixture.source, sourceApp, releaseCode);
                var targetTargets = ordinaryAgentTargets(fixture.target, targetApp, releaseCode);
                var original = fixture.source.caller(sourceApp, 1L);
                var policy = fixture.source.bean(AgentPolicyManagementService.class);
                var sourcePolicies = new ArrayList<io.saasforge.agent.core.policy.AgentPolicy>();
                var roots = new ArrayList<ExportRequest>();
                for (var kind : List.of(AgentPolicyScope.CAPABILITY, AgentPolicyScope.AGENT_RELEASE)) {
                    Long targetId = kind == AgentPolicyScope.CAPABILITY ? sourceTargets.capabilityId() : sourceTargets.releaseId();
                    var row = policy.put(original, new AgentGovernanceQueries.PutPolicy(kind, targetId,
                            new AgentPolicyContent(false, 2, 8, 2, 300_000L, 64_000L, 8_000L, 524_288L,
                                    AgentCapabilityRiskLevel.BUSINESS_MUTATION, AgentApprovalMode.DUAL), 0L));
                    var sourceRow = fixture.source.bean(AgentPolicyRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(sourceApp, original.tenantId())), row.policyId()).orElseThrow();
                    sourcePolicies.add(sourceRow);
                    String code = kind == AgentPolicyScope.CAPABILITY ? TwoEnvironmentAgentNativeAcceptanceTest.CAPABILITY_CODE : releaseCode;
                    roots.add(new ExportRequest(new ArtifactKey("AGENT_POLICY", "TENANT", original.appCode(), original.tenantContext().tenantCode(),
                            "RUNTIME:" + kind + ":TENANT:" + code + ":1"), row.policyId(), "agent"));
                }
                String operation = "policy-binding-collision:" + appIndex;
                var promotion = fixture.promote(roots, operation, sourceApp, targetApp);
                var bundle = fixture.source.bean(ReleasePromotionService.class).getBundle(fixture.source.access(sourceApp, 1L), promotion.sourceBundleId());
                assertThat(bundle.artifacts()).hasSize(2);
                var requirements = bundle.artifacts().stream().flatMap(artifact -> artifact.environmentRequirements().stream()).filter(value -> !value.kind().equals("TENANT")).toList();
                assertThat(requirements).extracting(value -> value.logicalKey()).doesNotHaveDuplicates();
                for (var artifact : bundle.artifacts()) assertThat(artifact.environmentRequirements().stream().filter(value -> !value.kind().equals("TENANT"))).singleElement().satisfies(value ->
                        assertThat(value.logicalKey()).isEqualTo(ArtifactBindingKeys.logicalKey(artifact.ref(), "agent.policy.target")));
                Long installation = fixture.bindAll(promotion, sourceApp, targetApp);
                assertThat(fixture.target.prepare(installation, targetApp)).isEqualTo(InstallationState.READY);
                var applied = fixture.target.apply(installation, operation + ":apply", targetApp);
                var targetRows = fixture.target.bean(AgentPolicyRepository.class);
                for (var item : applied.items()) {
                    var row = targetRows.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(targetApp, 1L)), item.nativeVersion().versionId()).orElseThrow();
                    assertThat(row.status()).isEqualTo(AgentPolicyStatus.ACTIVE);
                    assertThat(row.target().scopeRefId()).isEqualTo(row.target().scope() == AgentPolicyScope.CAPABILITY ? targetTargets.capabilityId() : targetTargets.releaseId());
                }
                fixture.target.restore(applied, operation + ":restore", targetApp);
                for (var item : applied.items()) assertThat(targetRows.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(targetApp, 1L)), item.nativeVersion().versionId()).orElseThrow().status())
                        .isEqualTo(AgentPolicyStatus.RETIRED);
                var sourceRows = fixture.source.bean(AgentPolicyRepository.class);
                for (var row : sourcePolicies) assertThat(sourceRows.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(sourceApp, original.tenantId())), row.id())).contains(row);
            }
        }
    }

    @Test void appAndGlobalRoutesBindTheirActualSeparateTargetCarriersInOneBundle() {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET,
                List.of(TwoEnvironmentSandboxNativeAcceptanceTest.SandboxConnectionConfiguration.class), Map.of(
                        "saasforge.sandbox.enabled", "true", "saasforge.sandbox.credentials.active-key-version", "v1",
                        "saasforge.sandbox.credentials.keys-by-version.v1", java.util.Base64.getEncoder().encodeToString(new byte[32])))) {
            var roots = new ArrayList<ExportRequest>();
            var sourceRows = fixture.source.bean(SandboxConfigurationRepository.class);
            var before = new ArrayList<io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxProviderRouteRow>();
            for (var scope : List.of(MetadataScope.APP, MetadataScope.GLOBAL)) {
                var caller = fixture.source.caller(fixture.source.appId, 1L);
                var actor = new SandboxConfigActor(caller.actor().actorType(), caller.actor().actorId());
                var sourceAuthors = fixture.source.bean(SandboxConfigurationService.class);
                var template = sourceAuthors.publishTemplate(new PublishTemplateCommand(scope == MetadataScope.APP ? fixture.source.appId : null,
                        scope, "source_collision_template", 1, SNAPSHOT, true, 0L, actor));
                var route = sourceAuthors.publishProviderRoute(new PublishProviderRouteCommand(fixture.source.appId, scope,
                        "route_collision", 1, scope, template.code(), 1, "native-http", "v1", "{}", true, 0L, actor));
                before.add(sourceRows.findProviderRoute(scope, scope == MetadataScope.APP ? fixture.source.appId : null, route.code(), 1).orElseThrow());
                roots.add(new ExportRequest(new ArtifactKey("SANDBOX_PROVIDER_ROUTE", scope.name(),
                        scope == MetadataScope.APP ? caller.appCode() : null, null, route.code()), route.id(), "sandbox"));
                var targetCaller = fixture.target.caller(fixture.target.appId, 1L);
                var targetActor = new SandboxConfigActor(targetCaller.actor().actorType(), targetCaller.actor().actorId());
                var targetAuthors = fixture.target.bean(SandboxConfigurationService.class);
                var carrier = targetAuthors.publishTemplate(new PublishTemplateCommand(scope == MetadataScope.APP ? fixture.target.appId : null,
                        scope, "target_carrier_" + scope.name().toLowerCase(java.util.Locale.ROOT), 1, SNAPSHOT, true, 0L, targetActor));
                targetAuthors.publishProviderRoute(new PublishProviderRouteCommand(fixture.target.appId, scope,
                        "actual_carrier_" + scope.name().toLowerCase(java.util.Locale.ROOT), 1, scope, carrier.code(), 1,
                        "native-http", "v1", "{}", true, 0L, targetActor));
            }
            var promotion = fixture.promote(roots, "route-binding-collision");
            var bundle = fixture.source.bean(ReleasePromotionService.class).getBundle(fixture.source.access(fixture.source.appId, 1L), promotion.sourceBundleId());
            assertThat(bundle.artifacts().stream().flatMap(artifact -> artifact.environmentRequirements().stream()))
                    .extracting(value -> value.logicalKey()).doesNotHaveDuplicates();
            for (var artifact : bundle.artifacts()) assertThat(artifact.environmentRequirements()).singleElement().satisfies(value ->
                    assertThat(value.logicalKey()).isEqualTo(ArtifactBindingKeys.logicalKey(artifact.ref(), "sandbox.route.configuration")));
            Long installation = fixture.bindAll(promotion, fixture.source.appId, fixture.target.appId);
            assertThat(fixture.target.prepare(installation)).isEqualTo(InstallationState.READY);
            var applied = fixture.target.apply(installation, "route-binding-collision:apply");
            var targetRows = fixture.target.bean(SandboxConfigurationRepository.class);
            for (var scope : List.of(MetadataScope.APP, MetadataScope.GLOBAL)) {
                Long owner = scope == MetadataScope.APP ? fixture.target.appId : null;
                var installed = targetRows.findProviderRoute(scope, owner, "route_collision", 1).orElseThrow();
                assertThat(installed.templateCode()).isEqualTo("target_carrier_" + scope.name().toLowerCase(java.util.Locale.ROOT));
                assertThat(installed.enabled()).isTrue();
            }
            fixture.target.restore(applied, "route-binding-collision:restore");
            for (var row : before) {
                assertThat(sourceRows.findProviderRoute(row.scope(), row.appId(), row.code(), 1)).contains(row);
                assertThat(targetRows.findProviderRoute(row.scope(), row.scope() == MetadataScope.APP ? fixture.target.appId : null,
                        row.code(), 1).orElseThrow().enabled()).isFalse();
            }
        }
    }

    private record Targets(Long capabilityId, Long releaseId) { }
    private static Targets ordinaryAgentTargets(TwoEnvironmentMetadataReleaseFixture.Environment environment, long app, String code) {
        var caller = environment.caller(app, 1L);
        var capabilities = environment.bean(AgentCapabilityPublicationService.class);
        var staged = capabilities.stage(caller, new AgentCapabilityPublicationService.StageCommand(io.saasforge.metadata.MetadataScope.TENANT,
                TwoEnvironmentAgentNativeAcceptanceTest.CAPABILITY_CODE, "Ordinary policy capability", 1,
                environment.bean(ObjectMapper.class).valueToTree(AgentCapabilityOwnedApplicationPostgresTest.definition().specification())));
        var capability = capabilities.publish(caller, io.saasforge.metadata.MetadataScope.TENANT, staged.id(), staged.versionNo());
        var agents = environment.bean(AgentDefinitionService.class);
        Long parent = agents.create(caller, new AgentDefinitionCommands.CreateDefinition(io.saasforge.metadata.MetadataScope.TENANT,
                code, "Ordinary policy release", "Exact published target binding")).definition().definitionId();
        var draft = agents.createRelease(caller, TwoEnvironmentAgentAvatarPinnedAcceptanceTest.draft(io.saasforge.metadata.MetadataScope.TENANT,
                parent, AgentReleaseOwnedApplicationPostgresTest.content(), "policy-target:" + app));
        Long release = agents.publish(caller, new AgentDefinitionCommands.PublishRelease(io.saasforge.metadata.MetadataScope.TENANT,
                parent, draft.releaseId(), draft.versionNo())).releaseId();
        return new Targets(capability.id(), release);
    }
}
