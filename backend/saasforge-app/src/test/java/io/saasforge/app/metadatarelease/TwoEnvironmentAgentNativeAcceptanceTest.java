package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.agentscope.skill.ReleasedAgentSkillRepository;
import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.application.capability.AgentCapabilityPublicationService;
import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.application.policy.AgentPolicyManagementService;
import io.saasforge.agent.application.query.AgentGovernanceQueries;
import io.saasforge.agent.application.runtime.EffectiveAgentPolicyResolver;
import io.saasforge.agent.application.skill.AgentSkillCommands;
import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.agent.application.skill.AgentSkillService;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.policy.AgentPolicyCodes;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityBindingProvider;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityDefinition;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Ordinary native publications cross actual HTTP receivers; only executable deployments are controlled. */
@Testcontainers
class TwoEnvironmentAgentNativeAcceptanceTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");
    static final String CAPABILITY_CODE = "two.environment.agent.read";
    static final String MCP_MANIFEST = digest("two-env-agent-mcp-resource-v1");
    private static final String EXECUTOR_MANIFEST = digest("two-env-agent-local-read-v1");
    private static final Set<String> TYPES = Set.of("AGENT_CAPABILITY", "AGENT_SKILL_RELEASE", "AGENT_RELEASE", "AGENT_POLICY");

    @Test
    void ordinaryAgentSourcesCloseRealDependenciesAndRestoreAfterHttpPromotionInTwoAppsAndOwners() {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET)) {
            for (int app : List.of(0, 1)) {
                long sourceApp = app == 0 ? fixture.source.appId : fixture.source.otherAppId;
                long targetApp = app == 0 ? fixture.target.appId : fixture.target.otherAppId;
                for (boolean tenant : List.of(false, true)) {
                    var graph = ordinarySource(fixture.source, sourceApp, tenant);
                    String operation = "agent-native:" + app + ":" + tenant;
                    var promoted = fixture.promote(graph.roots(), operation, sourceApp, targetApp);
                    var bundle = fixture.source.bean(ReleasePromotionService.class)
                            .getBundle(fixture.source.access(sourceApp, 1L), promoted.sourceBundleId());
                    assertThat(bundle.artifacts()).extracting(artifact -> artifact.ref().key().resourceType())
                            .containsAll(TYPES);
                    assertThat(bundle.artifacts()).hasSize(tenant ? 5 : 4);
                    assertThat(bundle.artifacts().stream().filter(artifact -> artifact.ref().key().resourceType().equals("AGENT_RELEASE"))
                            .findFirst().orElseThrow().dependencies()).hasSize(2);
                    assertThat(bundle.artifacts().stream().filter(artifact -> artifact.ref().key().resourceType().equals("AGENT_SKILL_RELEASE"))
                            .findFirst().orElseThrow().dependencies()).hasSize(1);
                    var requirements = bundle.artifacts().stream().flatMap(artifact -> artifact.environmentRequirements().stream()).toList();
                    Long installation = bindActualCandidates(fixture.target, targetApp, promoted.targetInstallationId(), requirements);
                    assertThat(fixture.target.prepare(installation, targetApp)).isEqualTo(InstallationState.READY);
                    var applied = fixture.target.apply(installation, operation + ":apply", targetApp);
                    assertThat(applied.items()).hasSize(tenant ? 5 : 4);
                    assertThat(applied.items()).allSatisfy(item -> {
                        assertThat(item.nativeVersion().versionId()).isPositive().isNotIn(graph.sourceVersionIds());
                        assertThat(item.plan().key().owner().appId()).isEqualTo(targetApp);
                    });
                    verifyRuntimeAndNativeReferences(fixture.target, targetApp, graph, applied);
                    fixture.target.restore(applied, operation + ":restore", targetApp);
                    verifyQualifiedWithdrawal(fixture.target, targetApp, graph, applied);
                    verifySourceRemainsPublished(fixture.source, sourceApp, graph);
                }
            }
        }
    }

    private static SourceGraph ordinarySource(TwoEnvironmentMetadataReleaseFixture.Environment source, long app, boolean tenant) {
        var administrator = source.caller(app, 1L);
        var caller = source.caller(app, 1L);
        var capService = source.bean(AgentCapabilityPublicationService.class);
        var specification = specification();
        var mapper = source.bean(ObjectMapper.class);
        var staged = capService.stage(administrator, new AgentCapabilityPublicationService.StageCommand(
                io.saasforge.metadata.MetadataScope.APP, CAPABILITY_CODE, "Controlled local read", tenant ? 2 : 1,
                mapper.valueToTree(specification)));
        var capability = capService.publish(administrator, io.saasforge.metadata.MetadataScope.APP, staged.id(), staged.versionNo());
        AgentCapabilityVersion tenantCapability = null;
        if (tenant) {
            // The ordinary capability publisher intentionally requires an ADMIN tenant. Keep that boundary explicit.
            var tenantStaged = capService.stage(administrator, new AgentCapabilityPublicationService.StageCommand(
                    io.saasforge.metadata.MetadataScope.TENANT, CAPABILITY_CODE, "Admin tenant local read", 1,
                    mapper.valueToTree(specification)));
            tenantCapability = capService.publish(administrator, io.saasforge.metadata.MetadataScope.TENANT,
                    tenantStaged.id(), tenantStaged.versionNo());
        }
        String scopeName = tenant ? "TENANT" : "APP";
        String codeSuffix = tenant ? "tenant" : "app";
        String skillCode = "two_environment_skill_" + codeSuffix;
        String releaseCode = "two_environment_agent_" + codeSuffix;
        var skillScope = io.saasforge.metadata.MetadataScope.valueOf(scopeName);
        var skills = source.bean(AgentSkillService.class);
        Long skillParent = skills.create(caller, new AgentSkillCommands.CreateDefinition(skillScope, skillCode,
                "Native two-environment skill", "Complete native skill content")).summary().definitionId();
        var skillContent = AgentSkillOwnedApplicationPostgresTest.content();
        var skillDraft = skills.createRelease(caller, new AgentSkillCommands.CreateRelease(skillScope, skillParent,
                skillContent.body(), skillContent.resourceRefs(), skillContent.applicability(), Set.of(), Set.of(capability.ref()),
                "ordinary-skill:" + app + ":" + scopeName));
        var skill = skills.publish(caller, new AgentSkillCommands.PublishRelease(skillScope, skillParent, skillDraft.releaseId(), skillDraft.versionNo()));
        var releases = source.bean(AgentDefinitionService.class);
        var releaseScope = io.saasforge.metadata.MetadataScope.valueOf(scopeName);
        Long releaseParent = releases.create(caller, new AgentDefinitionCommands.CreateDefinition(releaseScope, releaseCode,
                "Native two-environment Agent", "Full governed release")).definition().definitionId();
        AgentReleaseContent content = AgentReleaseOwnedApplicationPostgresTest.content();
        var releaseDraft = releases.createRelease(caller, new AgentDefinitionCommands.CreateRelease(releaseScope, releaseParent,
                content.systemInstruction(), content.modelProfileCode(), content.inputMessageClassification(), content.outputMessageClassification(),
                content.outputSchema(), content.retentionPolicy(), content.timingPolicy(), Set.of(capability.ref()),
                Set.of(new AgentSkillRef(skillCode, skill.releaseNo())), content.audiences(), content.allowedPrincipalTypes(),
                content.allowedAuthenticationMethods(), content.maxModelTurns(), content.maxToolCalls(), content.maxWriteActions(),
                content.maxWallClockMillis(), content.maxInputTokens(), content.maxOutputTokens(), content.maxOutputBytes(),
                content.minimumRiskLevel(), content.minimumApprovalMode(), "ordinary-agent:" + app + ":" + scopeName,
                content.modelParameterOverrides(), content.conversationExperience()));
        var release = releases.publish(caller, new AgentDefinitionCommands.PublishRelease(releaseScope, releaseParent,
                releaseDraft.releaseId(), releaseDraft.versionNo()));
        var policyContent = new AgentPolicyContent(false, 2, 8, 1, 300_000L, 16_000L, 2_000L, 65_536L,
                AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE);
        var policy = source.bean(AgentPolicyManagementService.class).put(caller, new AgentGovernanceQueries.PutPolicy(
                AgentPolicyScope.valueOf(scopeName), null, policyContent, 0));
        String tenantCode = tenant ? caller.tenantContext().tenantCode() : null;
        var roots = new ArrayList<ExportRequest>();
        roots.add(new ExportRequest(new ArtifactKey("AGENT_RELEASE", scopeName, caller.appCode(), tenantCode, releaseCode), release.releaseId(), "agent"));
        roots.add(new ExportRequest(new ArtifactKey("AGENT_POLICY", scopeName, caller.appCode(), tenantCode, AgentPolicyCodes.RUNTIME), policy.policyId(), "agent"));
        if (tenantCapability != null) roots.add(new ExportRequest(new ArtifactKey("AGENT_CAPABILITY", "TENANT", caller.appCode(),
                administrator.tenantContext().tenantCode(), CAPABILITY_CODE), tenantCapability.id(), "agent"));
        var ids = new ArrayList<Long>(List.of(capability.id(), skill.releaseId(), release.releaseId(), policy.policyId()));
        if (tenantCapability != null) ids.add(tenantCapability.id());
        AgentReleaseContent publishedContent = source.bean(AgentReleaseRepository.class)
                .findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(app, tenant ? caller.tenantId() : null)), release.releaseId())
                .orElseThrow().content();
        return new SourceGraph(tenant, skillCode, releaseCode, skillContent.body(), publishedContent, policyContent, List.copyOf(roots),
                Set.copyOf(ids), capability.id(), skill.releaseId(), release.releaseId(), policy.policyId());
    }

    private static Long bindActualCandidates(TwoEnvironmentMetadataReleaseFixture.Environment target, long app,
            Long installation, List<EnvironmentRequirement> requirements) {
        var distinct = new LinkedHashMap<String, EnvironmentRequirement>();
        requirements.forEach(requirement -> distinct.putIfAbsent(requirement.logicalKey(), requirement));
        var bindings = target.bean(EnvironmentBindingService.class);
        var access = target.access(app, 1L);
        var mapper = target.bean(ObjectMapper.class);
        for (var requirement : distinct.values().stream().sorted(Comparator.comparingInt(value -> value.kind().equals("TENANT") ? 0 : 1)).toList()) {
            String search = switch (requirement.kind()) {
                case "CODE_EXECUTOR" -> CAPABILITY_CODE;
                case "MODEL_PROFILE" -> "planner-safe";
                case "PERMISSION" -> "agent:capability:read";
                default -> "";
            };
            var candidates = bindings.candidates(access, installation, requirement.logicalKey(), new CandidateQuery(0, 100, search));
            BindingValue selected;
            if (requirement.kind().equals("TENANT")) {
                String sourceTenantCode;
                try { sourceTenantCode = mapper.readTree(requirement.contractJson()).path("sourceTenantCode").asText(); }
                catch (tools.jackson.core.JacksonException invalid) { throw new AssertionError(invalid); }
                long desiredTenant = sourceTenantCode.equals("tenant-a") ? target.tenantA : 1L;
                selected = candidates.items().stream().map(candidate -> candidate.value())
                        .filter(value -> value instanceof BindingValue.Tenant reference && reference.tenantId().equals(desiredTenant))
                        .findFirst().orElseThrow(() -> new AssertionError("Missing native tenant candidate: " + requirement));
            } else {
                assertThat(candidates.items()).as(requirement.kind() + ":" + requirement.logicalKey()).hasSize(1);
                selected = candidates.items().getFirst().value();
            }
            installation = bindings.bind(access, installation, requirement.logicalKey(), selected, 0).installationId();
        }
        return installation;
    }

    private static void verifyRuntimeAndNativeReferences(TwoEnvironmentMetadataReleaseFixture.Environment target, long app,
            SourceGraph graph, Receipt applied) {
        var owner = new NativeMetadataOwner(graph.tenant() ? MetadataScope.TENANT : MetadataScope.APP, app, graph.tenant() ? 1L : null);
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(app, owner.tenantId());
        var capabilityItem = item(applied, "AGENT_CAPABILITY", "APP");
        var skillItem = item(applied, "AGENT_SKILL_RELEASE", owner.scope().name());
        var releaseItem = item(applied, "AGENT_RELEASE", owner.scope().name());
        var policyItem = item(applied, "AGENT_POLICY", owner.scope().name());
        var capability = target.bean(AgentCapabilityRepository.class).findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.app(app)), capabilityItem.nativeVersion().versionId()).orElseThrow();
        var skill = target.bean(AgentSkillReleaseRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), skillItem.nativeVersion().versionId()).orElseThrow();
        AgentRelease release = target.bean(AgentReleaseRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), releaseItem.nativeVersion().versionId()).orElseThrow();
        assertThat(capability.status()).isEqualTo(AgentCapabilityVersionStatus.ACTIVE);
        assertThat(skill.status()).isEqualTo(AgentSkillReleaseStatus.ACTIVE);
        assertThat(skill.scope()).isEqualTo(scope);
        assertThat(skill.capabilityDependencies()).singleElement().satisfies(dependency -> {
            assertThat(dependency.capabilityVersionId()).isEqualTo(capability.id());
            assertThat(dependency.capabilityRef()).isEqualTo(capability.ref());
        });
        assertThat(release.status()).isEqualTo(AgentReleaseStatus.ACTIVE);
        assertThat(release.scope()).isEqualTo(scope);
        assertThat(release.content()).isEqualTo(graph.content());
        assertThat(release.capabilityBindings()).singleElement().satisfies(binding -> assertThat(binding.capabilityVersionId()).isEqualTo(capability.id()));
        assertThat(release.skillBindings()).singleElement().satisfies(binding -> {
            assertThat(binding.skillReleaseId()).isEqualTo(skill.id());
            assertThat(binding.skillRef()).isEqualTo(new AgentSkillRef(graph.skillCode(), skill.releaseNo()));
            assertThat(binding.contentHash()).isEqualTo(skill.contentHash());
        });
        var catalog = new ReleasedAgentSkillRepository(scope, release, target.bean(AgentSkillReleaseRepository.class))
                .withContext(() -> target.caller(app, 1L), row -> row.content().body());
        assertThat(catalog.getAllSkillNames()).containsExactly(graph.skillCode());
        assertThat(catalog.getSkill(graph.skillCode()).getSkillContent()).isEqualTo(graph.body());
        var policy = target.bean(AgentPolicyRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), policyItem.nativeVersion().versionId()).orElseThrow();
        assertThat(policy.status()).isEqualTo(AgentPolicyStatus.ACTIVE);
        assertThat(policy.content()).isEqualTo(graph.policy());
        assertThat(target.bean(EffectiveAgentPolicyResolver.class).resolve(new AgentRuntimeScope(graph.tenant() ? 1L : target.tenantA, app), release, capability).maxModelTurns()).isEqualTo(2);
        long otherApp = app == target.appId ? target.otherAppId : target.appId;
        assertThat(target.bean(AgentReleaseRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(otherApp, owner.tenantId())), release.id())).isEmpty();
        assertThat(target.bean(AgentSkillReleaseRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(otherApp, owner.tenantId())), skill.id())).isEmpty();
        assertThat(target.bean(AgentCapabilityRepository.class).findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.app(otherApp)), capability.id())).isEmpty();
        if (graph.tenant()) {
            assertThat(target.bean(AgentReleaseRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(app, target.tenantB)), release.id())).isEmpty();
            assertThat(target.bean(AgentSkillReleaseRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(app, target.tenantB)), skill.id())).isEmpty();
        }
        assertThat(target.jdbc.queryForObject("select count(*) from agent_alias where app_id=?", Long.class, app)).isZero();
    }

    private static void verifyQualifiedWithdrawal(TwoEnvironmentMetadataReleaseFixture.Environment target, long app,
            SourceGraph graph, Receipt applied) {
        var caller = target.caller(app, 1L);
        for (var item : applied.items()) {
            var owner = item.plan().key().owner();
            var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(app, owner.tenantId());
            Long id = item.nativeVersion().versionId();
            switch (item.plan().key().resourceType()) {
                case "AGENT_CAPABILITY" -> {
                    assertThat(target.bean(AgentCapabilityRepository.class).findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), id).orElseThrow().status()).isEqualTo(AgentCapabilityVersionStatus.RETIRED);
                    assertThat(target.bean(AgentCapabilityInstallationService.class).inspect(caller, owner, CAPABILITY_CODE).selected()).isNull();
                }
                case "AGENT_SKILL_RELEASE" -> {
                    assertThat(target.bean(AgentSkillReleaseRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), id).orElseThrow().status()).isEqualTo(AgentSkillReleaseStatus.RETIRED);
                    assertThat(target.bean(AgentSkillInstallationService.class).inspect(caller, owner, graph.skillCode()).selected()).isNull();
                }
                case "AGENT_RELEASE" -> {
                    assertThat(target.bean(AgentReleaseRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), id).orElseThrow().status()).isEqualTo(AgentReleaseStatus.RETIRED);
                    assertThat(target.bean(AgentReleaseInstallationService.class).inspect(caller, owner, graph.releaseCode()).selected()).isNull();
                }
                case "AGENT_POLICY" -> {
                    var policies = target.bean(AgentPolicyRepository.class);
                    assertThat(policies.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), id).orElseThrow().status()).isEqualTo(AgentPolicyStatus.RETIRED);
                    assertThat(policies.findVisibleActiveByTarget(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), AgentPolicyScope.valueOf(owner.scope().name()), null, AgentPolicyCodes.RUNTIME)).isEmpty();
                }
                default -> throw new AssertionError("Unexpected metadata family");
            }
        }
        var releaseItem = item(applied, "AGENT_RELEASE", graph.tenant() ? "TENANT" : "APP");
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(app, graph.tenant() ? 1L : null);
        var release = target.bean(AgentReleaseRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), releaseItem.nativeVersion().versionId()).orElseThrow();
        assertThatThrownBy(() -> new ReleasedAgentSkillRepository(scope, release, target.bean(AgentSkillReleaseRepository.class)).getAllSkillNames())
                .isInstanceOf(IllegalStateException.class);
    }

    private static void verifySourceRemainsPublished(TwoEnvironmentMetadataReleaseFixture.Environment source, long app, SourceGraph graph) {
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(app, graph.tenant() ? 1L : null);
        assertThat(source.bean(AgentCapabilityRepository.class).findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.app(app)), graph.capabilityId()).orElseThrow().status()).isEqualTo(AgentCapabilityVersionStatus.ACTIVE);
        if (graph.tenant()) {
            Long tenantCapabilityId = graph.roots().stream().filter(root -> root.key().resourceType().equals("AGENT_CAPABILITY"))
                    .findFirst().orElseThrow().localVersionId();
            assertThat(source.bean(AgentCapabilityRepository.class).findVisibleVersionById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(app, 1L)), tenantCapabilityId)
                    .orElseThrow().status()).isEqualTo(AgentCapabilityVersionStatus.ACTIVE);
        }
        assertThat(source.bean(AgentSkillReleaseRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), graph.skillId()).orElseThrow().status()).isEqualTo(AgentSkillReleaseStatus.ACTIVE);
        assertThat(source.bean(AgentReleaseRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), graph.releaseId()).orElseThrow().content()).isEqualTo(graph.content());
        assertThat(source.bean(AgentReleaseRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), graph.releaseId()).orElseThrow().status()).isEqualTo(AgentReleaseStatus.ACTIVE);
        assertThat(source.bean(AgentPolicyRepository.class).findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), graph.policyId()).orElseThrow().status()).isEqualTo(AgentPolicyStatus.ACTIVE);
    }

    private static AppliedItem item(Receipt receipt, String type, String scope) {
        return receipt.items().stream().filter(item -> item.plan().key().resourceType().equals(type)
                && item.plan().key().owner().scope().name().equals(scope)).findFirst().orElseThrow();
    }

    private static AgentCapabilitySpecification specification() {
        return AgentCapabilityOwnedApplicationPostgresTest.definition().specification();
    }

    private static String digest(String value) { return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8)); }

    private record SourceGraph(boolean tenant, String skillCode, String releaseCode, String body, AgentReleaseContent content,
            AgentPolicyContent policy, List<ExportRequest> roots, Set<Long> sourceVersionIds, Long capabilityId, Long skillId, Long releaseId, Long policyId) { }

    @TestConfiguration(proxyBeanMethods = false)
    static class AgentExternalConfiguration {
        @Bean
        LocalTrustedCapabilityBindingProvider twoEnvironmentAgentExecutor() {
            var declaration = new LocalTrustedCapabilityDefinition(CAPABILITY_CODE, specification().inputSchema(), specification().outputSchema(), EXECUTOR_MANIFEST);
            return new LocalTrustedCapabilityBindingProvider() {
                @Override public LocalTrustedCapabilityDefinition definition() { return declaration; }
                @Override public boolean supports(AgentCapabilityVersion version) {
                    return version.executionTarget() == AgentCapabilityExecutionTarget.LOCAL_TRUSTED
                            && version.ref().capabilityCode().equals(CAPABILITY_CODE)
                            && version.inputSchema().equals(declaration.inputSchema()) && version.outputSchema().equals(declaration.outputSchema());
                }
                @Override public CapabilityDispatchResult execute(CapabilityExecutionCommand command) {
                    throw new IllegalStateException("CAPABILITY_EXECUTION_NOT_PART_OF_METADATA_ACCEPTANCE");
                }
            };
        }

        @Bean
        AiModelProvider twoEnvironmentAgentModelProvider() {
            return new AiModelProvider() {
                @Override public String providerCode() { return "two-env-agent-provider"; }
                @Override public Set<AiProviderCapability> capabilities() {
                    return Set.of(AiProviderCapability.MULTI_MESSAGE, AiProviderCapability.NATIVE_TOOL_CALLING, AiProviderCapability.STRUCTURED_OUTPUT);
                }
                @Override public AiModelResponse generate(AiModelRequest request) {
                    throw new IllegalStateException("EXTERNAL_INFERENCE_NOT_PART_OF_METADATA_ACCEPTANCE");
                }
            };
        }
    }
}
