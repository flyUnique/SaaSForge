package io.saasforge.app.metadatarelease;

import io.saasforge.agent.application.security.AgentManagementAccess;
import io.saasforge.metadata.MetadataScope;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.application.definition.AgentReleaseInstallationService;
import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.agent.autoconfigure.AgentCapabilityInstallationAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentReleaseInstallationAutoConfiguration;
import io.saasforge.agent.autoconfigure.AgentSkillInstallationAutoConfiguration;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.metadata.AgentCapabilityDeploymentPort;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.app.metadatarelease.adapter.AgentCapabilityMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableContent;
import io.saasforge.app.metadatarelease.adapter.AgentReleaseMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.AgentReleasePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.AgentReleasePortableContent;
import io.saasforge.app.metadatarelease.adapter.AgentSkillMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.AgentSkillPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.AgentSkillPortableContent;
import io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.application.MetadataRevertPlanner;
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
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import io.saasforge.agent.core.directory.AgentDirectories.Kind;
import io.saasforge.agent.core.directory.AgentLifecycle;
import io.saasforge.agent.core.directory.AgentLifecycle.Command;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real native identities and transactions; external code/model admission uses controlled fixture ports. */
@ImportAutoConfiguration({AgentCapabilityInstallationAutoConfiguration.class,
        AgentSkillInstallationAutoConfiguration.class, AgentReleaseInstallationAutoConfiguration.class})
@Import({AgentCapabilityOwnedApplicationPostgresTest.ResourceFixture.class,
        AgentSkillOwnedApplicationPostgresTest.ResourceFixture.class,
        AgentReleaseOwnedApplicationPostgresTest.ResourceFixture.class})
class AgentPinnedGraphPublicationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired AgentCapabilityInstallationService capabilityService;
    @Autowired AgentManagementAccess managementAccess;
    @Autowired io.saasforge.agent.application.directory.AgentLifecycleService lifecycle;
    @Autowired AgentSkillInstallationService skillService;
    @Autowired AgentReleaseInstallationService releaseService;
    @Autowired AgentCapabilityPortableArtifactExporter capabilityExporter;
    @Autowired AgentSkillPortableArtifactExporter skillExporter;
    private AgentReleasePortableArtifactExporter releaseExporter;
    @Autowired io.saasforge.agent.port.metadata.AgentCapabilityRepository capabilityRows;
    @Autowired io.saasforge.agent.port.metadata.AgentSkillReleaseRepository skillRows;
    @Autowired io.saasforge.agent.port.metadata.AgentModelProfileCompatibilityPort modelCompatibility;
    @Autowired io.saasforge.iam.application.IamPermissionBindingCatalog permissionCatalog;
    @Autowired AgentCapabilityDeploymentPort deployment;
    @Autowired AgentMcpConnectionRepository connections;
    @Autowired IamAuthenticationService authentication;
    @Autowired io.saasforge.iam.port.IamAppRepository apps;
    @Autowired io.saasforge.metadatarelease.port.ReleasePromotionRepository receptions;
    @Autowired io.saasforge.agent.port.metadata.AgentDefinitionRepository agentDefinitions;
    @Autowired io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository skillDefinitions;
    @Autowired Clock clock;
    @Autowired io.saasforge.agent.port.metadata.AgentAliasRepository aliases;
    @Autowired io.saasforge.agent.port.metadata.AgentPublicationSelectionPort selections;
    private final PortableArtifactJson portable = new PortableArtifactJson();

    static Stream<NativeMetadataOwner> owners() {
        return Stream.of(new NativeMetadataOwner(MetadataScope.APP, 1L, null), new NativeMetadataOwner(MetadataScope.TENANT, 1L, 1L),
                new NativeMetadataOwner(MetadataScope.APP, 2L, null), new NativeMetadataOwner(MetadataScope.TENANT, 2L, 1L));
    }

    private static void assertPreservedRuntime(RuntimeImpact impact) {
        assertThat(impact.status()).isEqualTo(RuntimeImpact.Status.KNOWN);
        assertThat(impact.effects()).filteredOn(effect -> effect.field() == RuntimeImpact.Field.ENABLED).singleElement().satisfies(effect -> {
            assertThat(effect.before()).isEqualTo(new RuntimeImpact.BooleanValue(true));
            assertThat(effect.proposed()).isEqualTo(new RuntimeImpact.BooleanValue(true));
        });
        impact.effects().stream().filter(effect -> effect.field() == RuntimeImpact.Field.AGENT_ALIASES).forEach(effect -> {
            assertThat(effect.before()).isEqualTo(new RuntimeImpact.UnavailableValue());
            assertThat(effect.proposed()).isEqualTo(new RuntimeImpact.UnchangedValue());
        });
    }

    @ParameterizedTest @MethodSource("owners")
    void sameParentsPublishSixExactVersionsAndWithdrawTheQualifiedGraphWithoutChangingAliases(NativeMetadataOwner owner) {
        var profiles = mock(io.saasforge.ai.port.AiModelProfileRegistry.class);
        when(profiles.resolve(owner.appId(), "planner-safe")).thenReturn(new io.saasforge.ai.core.AiModelProfile("planner-safe", "controlled", "model", 4096, 1024));
        releaseExporter = new AgentReleasePortableArtifactExporter(releaseService, capabilityRows, skillRows, skillExporter,
                capabilityExporter, authentication, profiles, modelCompatibility,
                mock(io.saasforge.app.metadatarelease.adapter.AgentReleaseAvatarSourcePort.class), portable);
        var access = access(owner.appId());
        var graph = graph(access, owner);
        var contributors = contributors();
        var installation = prepare(access, owner, graph, contributors);
        var plans = new LinkedHashMap<ArtifactRef, ItemPlan>();
        for (var ready : installation.prepared()) {
            var plan = contributors.get(ready.reference().source().key().resourceType())
                    .preview(access, installation.id(), ready, Map.copyOf(plans));
            assertThat(plan.findings()).isEmpty();
            plans.put(plan.source(), plan);
        }
        for (String type : contributors.keySet()) {
            assertThat(plans.values().stream().filter(value -> value.key().resourceType().equals(type)).map(ItemPlan::action))
                    .containsExactly(Action.PUBLISH, Action.PUBLISH_PINNED);
        }
        long aliases = jdbc.queryForObject("select count(*) from agent_alias", Long.class);
        long versionsBefore = nativeVersionCount();
        long actionsBefore = nativeActionCount();
        long coordinatesBefore = publicationCoordinateCount();
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            publish(access, installation.id(), plans, contributors);
            throw new IllegalStateException("INJECTED_PINNED_GRAPH_FAILURE");
        })).hasMessage("INJECTED_PINNED_GRAPH_FAILURE");
        assertThat(nativeVersionCount()).isEqualTo(versionsBefore);
        assertThat(nativeActionCount()).isEqualTo(actionsBefore);
        assertThat(publicationCoordinateCount()).isEqualTo(coordinatesBefore);
        assertThat(releaseService.inspect(access.securityContext(), owner, graph.get(4).ref().key().resourceCode()).selected()).isNull();

        var applied = transactions.execute(status -> publish(access, installation.id(), plans, contributors));
        assertThat(applied).hasSize(6);
        assertThat(applied.values().stream().map(value -> value.nativeVersion().versionId()).distinct()).hasSize(6);
        var firstCapability = applied.get(graph.get(0).ref()).nativeVersion().versionId();
        var secondCapability = applied.get(graph.get(1).ref()).nativeVersion().versionId();
        for (int ordinal = 0; ordinal < 2; ordinal++) {
            Long expectedCapability = ordinal == 0 ? firstCapability : secondCapability;
            var skill = skillService.export(access.securityContext(), owner, graph.get(2).ref().key().resourceCode(),
                    applied.get(graph.get(2 + ordinal).ref()).nativeVersion().versionId()).release();
            var release = releaseService.export(access.securityContext(), owner, graph.get(4).ref().key().resourceCode(),
                    applied.get(graph.get(4 + ordinal).ref()).nativeVersion().versionId()).release();
            assertThat(skill.capabilityDependencies()).singleElement().satisfies(binding ->
                    assertThat(binding.capabilityVersionId()).isEqualTo(expectedCapability));
            assertThat(release.skillBindings()).singleElement().satisfies(binding ->
                    assertThat(binding.skillReleaseId()).isEqualTo(skill.id()));
        }
        assertThat(capabilityService.inspect(access.securityContext(), owner, graph.get(0).ref().key().resourceCode()).selected().id()).isEqualTo(firstCapability);
        assertThat(skillService.inspect(access.securityContext(), owner, graph.get(2).ref().key().resourceCode()).selected().id())
                .isEqualTo(applied.get(graph.get(2).ref()).nativeVersion().versionId());
        assertThat(releaseService.inspect(access.securityContext(), owner, graph.get(4).ref().key().resourceCode()).selected().id())
                .isEqualTo(applied.get(graph.get(4).ref()).nativeVersion().versionId());
        assertThat(jdbc.queryForObject("select count(*) from agent_alias", Long.class)).isEqualTo(aliases);
        var heads = new LinkedHashMap<ResourceKey, TargetHead>();
        applied.values().forEach(value -> heads.put(value.plan().key(), contributors.get(value.plan().key().resourceType()).inspectHead(access, value.plan())));
        var versions = new LinkedHashMap<ArtifactRef, NativeVersion>();
        applied.forEach((ref, value) -> versions.put(ref, value.nativeVersion()));
        var view = new ApplicationView(Operation.APPLY, plans, Map.of(), versions, heads);
        contributors.values().forEach(value -> assertThat(value.validateFinalState(access, view).valid()).isTrue());
        var reuseInstallation = prepare(access, owner, graph, contributors);
        var reusePlans = new LinkedHashMap<ArtifactRef, ItemPlan>();
        for (var ready : reuseInstallation.prepared()) {
            var plan = contributors.get(ready.reference().source().key().resourceType()).preview(access, reuseInstallation.id(), ready, Map.copyOf(reusePlans));
            assertThat(plan.findings()).isEmpty(); reusePlans.put(plan.source(), plan);
        }
        for (String type : contributors.keySet())
            assertThat(reusePlans.values().stream().filter(value -> value.key().resourceType().equals(type)).map(ItemPlan::action))
                    .containsExactly(Action.REUSE, Action.REUSE_PINNED);
        long countBeforeReuse = nativeVersionCount();
        var reused = transactions.execute(status -> publish(access, reuseInstallation.id(), reusePlans, contributors));
        reused.forEach((source, item) -> {
            assertThat(item.nativeVersion().versionId()).isEqualTo(applied.get(source).nativeVersion().versionId());
            assertThat(item.before()).isEqualTo(item.after());
        });
        assertThat(nativeVersionCount()).isEqualTo(countBeforeReuse);
        var reuseReverts = new LinkedHashMap<ArtifactRef, RevertItemPlan>();
        reused.values().forEach(item -> reuseReverts.put(item.plan().source(), contributors.get(item.plan().key().resourceType())
                .previewRevert(access, item, heads.get(item.plan().key()), Map.copyOf(reuseReverts), reused)));
        long actionsBeforeImpact = nativeActionCount();
        reuseReverts.values().forEach(plan -> assertPreservedRuntime(contributors.get(plan.key().resourceType())
                .restoreRuntimeImpact(access, plan, Map.copyOf(reuseReverts))));
        assertThat(nativeActionCount()).isEqualTo(actionsBeforeImpact);
        var reusedWithdrawal = transactions.execute(status -> withdraw(access, reuseInstallation.id(), new MetadataRevertPlanner().order(List.copyOf(reuseReverts.values())), contributors));
        assertFinalRevert(access, reuseReverts, reusedWithdrawal, contributors);
        heads.forEach((key, head) -> assertThat(contributors.get(key.resourceType()).inspectHead(access,
                plans.values().stream().filter(value -> value.key().equals(key)).findFirst().orElseThrow())).isEqualTo(head));
        assertThat(nativeVersionCount()).isEqualTo(countBeforeReuse);
        var reverts = new LinkedHashMap<ArtifactRef, RevertItemPlan>();
        for (var item : applied.values()) {
            var plan = contributors.get(item.plan().key().resourceType()).previewRevert(access, item,
                    heads.get(item.plan().key()), Map.copyOf(reverts), Map.copyOf(applied));
            assertThat(plan.findings()).as(plan.source().versionIdentity()).isEmpty();
            reverts.put(plan.source(), plan);
        }
        reverts.values().stream().filter(plan -> plan.applied().plan().action().preservesHead()).forEach(plan ->
                assertPreservedRuntime(contributors.get(plan.key().resourceType()).restoreRuntimeImpact(access, plan, Map.copyOf(reverts))));
        var ordered = new MetadataRevertPlanner().order(List.copyOf(reverts.values()));
        long actionsBeforeWithdrawal = nativeActionCount();
        reverts.values().forEach(value -> contributors.get(value.key().resourceType())
                .revalidateRevert(access, installation.id(), value, Map.copyOf(reverts)));
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            withdraw(access, installation.id(), ordered, contributors);
            throw new IllegalStateException("INJECTED_PINNED_WITHDRAW_FAILURE");
        })).hasMessage("INJECTED_PINNED_WITHDRAW_FAILURE");
        assertThat(nativeActionCount()).isEqualTo(actionsBeforeWithdrawal);
        heads.forEach((key, head) -> assertThat(contributors.get(key.resourceType()).inspectHead(access,
                plans.values().stream().filter(value -> value.key().equals(key)).findFirst().orElseThrow())).isEqualTo(head));
        var withdrawn = transactions.execute(status -> withdraw(access, installation.id(), ordered, contributors));
        assertFinalRevert(access, reverts, withdrawn, contributors);
        assertThat(capabilityService.inspect(access.securityContext(), owner, graph.get(0).ref().key().resourceCode()).selected()).isNull();
        var skillAfter = skillService.inspect(access.securityContext(), owner, graph.get(2).ref().key().resourceCode());
        var releaseAfter = releaseService.inspect(access.securityContext(), owner, graph.get(4).ref().key().resourceCode());
        assertThat(skillAfter.selected()).isNull();
        assertThat(skillAfter.root().name()).isEqualTo("Original skill author");
        assertThat(releaseAfter.selected()).isNull();
        assertThat(releaseAfter.root().name()).isEqualTo("Original release author");
        assertThat(jdbc.queryForObject("select count(*) from agent_alias", Long.class)).isEqualTo(aliases);
        assertThat(jdbc.queryForObject("select count(*) from agent_capability_version where status='RETIRED' and capability_id=?", Long.class,
                applied.get(graph.get(0).ref()).nativeVersion().resourceId())).isEqualTo(2);
    }

    @ParameterizedTest @MethodSource("owners")
    void ordinaryPublicationSynchronizesCurrentAndRetirementNeverPromotesPinsOrRevivesPriorHistory(NativeMetadataOwner owner) {
        var caller = context(owner.appId());
        var definition = AgentCapabilityOwnedApplicationPostgresTest.definition();
        var firstPrepared = capabilityService.prepare(caller, owner, reference(), definition, access(caller.appId()).requireExecutionFence());
        var first = transactions.execute(status -> capabilityService.publish(caller, firstPrepared,
                capabilityService.inspect(caller, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var secondPrepared = capabilityService.prepare(caller, owner, reference(), definition, access(caller.appId()).requireExecutionFence());
        var second = transactions.execute(status -> capabilityService.publish(caller, secondPrepared,
                capabilityService.inspect(caller, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var handler = mock(io.saasforge.agent.port.runtime.LocalTrustedCapabilityHandler.class);
        when(handler.supports(any())).thenReturn(true);
        var ordinary = new io.saasforge.agent.application.capability.AgentCapabilityPublicationService(capabilityRows, List.of(handler), List.of(),
                io.saasforge.agent.core.crypto.AgentCanonicalJson.nativeMapper(), transactions, IdWorker::getId, clock, selections, managementAccess);
        var ordinaryOwner = owner.tenantId() == null ? io.saasforge.metadata.MetadataScope.APP
                : io.saasforge.metadata.MetadataScope.TENANT;
        // The current installation still needs this exact predecessor for restoration.
        var predecessor = new Command(ordinaryOwner, first.version().id(), first.version().versionNo(),
                "retire previous selection", "previous-" + first.version().id());
        assertThatThrownBy(() -> lifecycle.apply(caller, Kind.CAPABILITY, first.version().capabilityId(), AgentLifecycle.Action.RETIRE, predecessor))
                .hasMessage("AGENT_LIFECYCLE_IN_USE");
        assertThat(capabilityService.export(caller, owner, definition.code(), first.version().id()).version().status())
                .isEqualTo(io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.ACTIVE);
        lifecycle.apply(caller, Kind.CAPABILITY, first.version().capabilityId(), AgentLifecycle.Action.SECURITY_RETIRE,
                new Command(ordinaryOwner, first.version().id(), first.version().versionNo(),
                        "revoke previous selection", "revoke-" + first.version().id()));
        var current = capabilityService.inspect(caller, owner, definition.code());
        assertThat(current.selected().id()).isEqualTo(second.version().id());
        long countBeforeRejectedRestore = nativeVersionCount();
        assertThatThrownBy(() -> capabilityService.prepareRestoration(caller, secondPrepared, second.version().id(), current, definition, access(caller.appId()).requireExecutionFence()))
                .hasMessage("AGENT_NATIVE_RESTORATION_PREVIOUS_RETIRED");
        assertThat(nativeVersionCount()).isEqualTo(countBeforeRejectedRestore);
        var pinPrepared = capabilityService.prepare(caller, owner, reference(), definition, access(caller.appId()).requireExecutionFence());
        var pin = transactions.execute(status -> capabilityService.publish(caller, pinPrepared,
                capabilityService.inspect(caller, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.PINNED));
        lifecycle.apply(caller, Kind.CAPABILITY,
                second.version().capabilityId(), AgentLifecycle.Action.RETIRE,
                new Command(ordinaryOwner, second.version().id(),
                        second.version().versionNo(), "retire exact version", "retire-" + second.version().id()));
        var none = capabilityService.inspect(caller, owner, definition.code());
        assertThat(none.selected()).isNull(); assertThat(none.withdrawn()).isFalse();
        assertThat(capabilityService.export(caller, owner, definition.code(), pin.version().id()).version().status())
                .isEqualTo(io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.ACTIVE);
        var specification = (tools.jackson.databind.node.ObjectNode) io.saasforge.agent.core.crypto.AgentCanonicalJson.nativeMapper().valueToTree(definition.specification());
        var staged = ordinary.stage(caller, new io.saasforge.agent.application.capability.AgentCapabilityPublicationService.StageCommand(
                ordinaryOwner, definition.code(), definition.name(), 4, specification));
        var published = ordinary.publish(caller, ordinaryOwner, staged.id(), staged.versionNo());
        assertThat(capabilityService.inspect(caller, owner, definition.code()).selected().id()).isEqualTo(published.id());
        lifecycle.apply(caller, Kind.CAPABILITY,
                published.capabilityId(), AgentLifecycle.Action.RETIRE,
                new Command(ordinaryOwner, published.id(),
                        published.versionNo(), "retire exact version", "retire-" + published.id()));
        assertThat(capabilityService.inspect(caller, owner, definition.code()).selected()).isNull();
        assertThat(capabilityService.export(caller, owner, definition.code(), pin.version().id()).version().status())
                .isEqualTo(io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.ACTIVE);
    }

    @ParameterizedTest @MethodSource("owners")
    void explicitNoneAndMissingAuthorRemainAbsentWhilePinnedNativeHistoryIsRetained(NativeMetadataOwner owner) {
        var caller = context(owner.appId()); var definition = AgentCapabilityOwnedApplicationPostgresTest.definition();
        var currentPrepared = capabilityService.prepare(caller, owner, reference(), definition, access(caller.appId()).requireExecutionFence());
        var selected = transactions.execute(status -> capabilityService.publish(caller, currentPrepared,
                capabilityService.inspect(caller, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var pinPrepared = capabilityService.prepare(caller, owner, reference(), definition, access(caller.appId()).requireExecutionFence());
        var pin = transactions.execute(status -> capabilityService.publish(caller, pinPrepared,
                capabilityService.inspect(caller, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.PINNED));
        var beforeRestore = capabilityService.inspect(caller, owner, definition.code());
        var restore = capabilityService.prepareRestoration(caller, currentPrepared, selected.version().id(), beforeRestore, null, access(caller.appId()).requireExecutionFence());
        transactions.executeWithoutResult(status -> capabilityService.restore(caller, currentPrepared, selected.version().id(), beforeRestore, restore));
        var none = capabilityService.inspect(caller, owner, definition.code());
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> selections.select(caller,
                new io.saasforge.metadata.installation.NativeInstallationJournal.Key("AGENT_CAPABILITY", owner, definition.code()),
                none.root().id(), IdWorker.getId(), false))).hasMessage("AGENT_PUBLICATION_SELECTION_REJECTED");
        assertThat(capabilityService.inspect(caller, owner, definition.code())).isEqualTo(none);
        assertThat(none.selected()).isNull(); assertThat(none.withdrawn()).isTrue();
        assertThat(capabilityRows.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId())), definition.code())).isEmpty();
        assertThat(capabilityService.export(caller, owner, definition.code(), pin.version().id()).version().status())
                .isEqualTo(io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.ACTIVE);
        transactions.executeWithoutResult(status -> capabilityService.withdrawPinned(caller, pinPrepared, pin.version().id(), none));
        var finalState = capabilityService.inspect(caller, owner, definition.code());
        assertThat(finalState.selected()).isNull(); assertThat(finalState.withdrawn()).isTrue();
        assertThat(finalState.history().retainedCount()).isEqualTo(2);
        assertThat(finalState.history().maxOrdinal()).isEqualTo(2);
        assertThat(capabilityRows.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId())), definition.code())).isEmpty();
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> capabilityService.withdrawPinned(caller, pinPrepared, pin.version().id(), finalState)))
                .hasMessage("AGENT_CAPABILITY_INSTALLATION_CHANGED");
    }

    @ParameterizedTest @MethodSource("owners")
    void pinnedReleasePreservesAnExistingAliasAndItsCurrentAuthorProjection(NativeMetadataOwner owner) {
        var caller = context(owner.appId());
        var definition = AgentReleaseOwnedApplicationPostgresTest.definition();
        var currentPrepared = releaseService.prepare(caller, owner, reference(), definition, access(caller.appId()).requireExecutionFence());
        var current = transactions.execute(status -> releaseService.publish(caller, currentPrepared,
                releaseService.inspect(caller, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.CURRENT));
        var alias = new io.saasforge.agent.core.definition.AgentAlias(IdWorker.getId(),
                io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId()), current.release().definitionId(), "stable",
                current.release().id(), io.saasforge.agent.core.definition.AgentAliasStatus.ACTIVE,
                caller.actor().actorId(), clock.instant(), null, null, 0);
        transactions.executeWithoutResult(status -> aliases.insert(alias));
        var persistedAlias = aliases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(alias.scope()), alias.id()).orElseThrow();
        var pinnedDefinition = new AgentReleaseInstallationService.Definition(definition.code(), "Pinned author", "Pinned description",
                definition.content(), definition.capabilities(), definition.skills());
        var pinPrepared = releaseService.prepare(caller, owner, reference(), pinnedDefinition, access(caller.appId()).requireExecutionFence());
        var pin = transactions.execute(status -> releaseService.publish(caller, pinPrepared,
                releaseService.inspect(caller, owner, definition.code()), io.saasforge.agent.port.metadata.AgentPublicationDisposition.PINNED));
        var observed = releaseService.inspect(caller, owner, definition.code());
        assertThat(observed.selected().id()).isEqualTo(current.release().id());
        assertThat(releaseService.projection(observed)).isEqualTo(definition);
        assertThat(aliases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(alias.scope()), alias.id())).contains(persistedAlias);
        assertThatThrownBy(() -> releaseService.prepareRestoration(caller, currentPrepared, current.release().id(), observed, null, access(caller.appId()).requireExecutionFence()))
                .hasMessage("AGENT_NATIVE_RESTORATION_REFERENCED");
        transactions.executeWithoutResult(status -> releaseService.withdrawPinned(caller, pinPrepared, pin.release().id(), observed));
        assertThat(releaseService.inspect(caller, owner, definition.code()).selected().id()).isEqualTo(current.release().id());
        assertThat(aliases.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(alias.scope()), alias.id())).contains(persistedAlias);
    }

    private static io.saasforge.metadata.installation.NativeInstallationReference reference() {
        return new io.saasforge.metadata.installation.NativeInstallationReference(IdWorker.getId(), 1, "a".repeat(64));
    }

    private Map<ArtifactRef, AppliedItem> publish(ReleaseAccess access, Long installationId,
            Map<ArtifactRef, ItemPlan> plans, Map<String, MetadataApplicationContributor> contributors) {
        var observed = new LinkedHashMap<ResourceKey, TargetHead>();
        var versions = new LinkedHashMap<ArtifactRef, NativeVersion>();
        var results = new LinkedHashMap<ArtifactRef, AppliedItem>();
        for (var plan : plans.values()) {
            var contributor = contributors.get(plan.key().resourceType());
            var head = observed.getOrDefault(plan.key(), contributor.lockHead(access, plan));
            var item = contributor.apply(access, installationId, plan, head, Map.copyOf(versions));
            results.put(plan.source(), item); versions.put(plan.source(), item.nativeVersion()); observed.put(plan.key(), item.after());
        }
        return java.util.Collections.unmodifiableMap(results);
    }

    private Map<ArtifactRef, AppliedItem> withdraw(ReleaseAccess access, Long installationId, List<RevertItemPlan> plans,
            Map<String, MetadataApplicationContributor> contributors) {
        var observed = new LinkedHashMap<ResourceKey, TargetHead>();
        var versions = new LinkedHashMap<ArtifactRef, NativeVersion>();
        var results = new LinkedHashMap<ArtifactRef, AppliedItem>();
        for (var plan : plans) {
            var contributor = contributors.get(plan.key().resourceType());
            var head = observed.getOrDefault(plan.key(), contributor.lockRevertHead(access, plan));
            var item = contributor.revert(access, installationId, plan, head, Map.copyOf(versions));
            observed.put(plan.key(), item.after()); versions.put(plan.source(), item.nativeVersion());
            results.put(plan.source(), item);
        }
        return java.util.Collections.unmodifiableMap(results);
    }

    private void assertFinalRevert(ReleaseAccess access, Map<ArtifactRef, RevertItemPlan> plans,
            Map<ArtifactRef, AppliedItem> withdrawn, Map<String, MetadataApplicationContributor> contributors) {
        var versions = new LinkedHashMap<ArtifactRef, NativeVersion>();
        var heads = new LinkedHashMap<ResourceKey, TargetHead>();
        withdrawn.forEach((source, item) -> {
            versions.put(source, item.nativeVersion());
            heads.put(item.plan().key(), item.after());
        });
        var view = new ApplicationView(Operation.REVERT, Map.of(), plans, versions, heads);
        contributors.values().forEach(contributor -> assertThat(contributor.validateFinalState(access, view).valid()).isTrue());
    }

    private long nativeActionCount() {
        return jdbc.queryForObject("select count(*) from metadata_native_installation_action", Long.class);
    }

    private long publicationCoordinateCount() {
        return jdbc.queryForObject("select count(*) from agent_metadata_installation_publication", Long.class);
    }

    private long nativeVersionCount() {
        return jdbc.queryForObject("select (select count(*) from agent_capability_version) + (select count(*) from agent_skill_release) + (select count(*) from agent_release)", Long.class);
    }

    private Map<String, MetadataApplicationContributor> contributors() {
        var tenants = new TenantBindingResolver(authentication, apps);
        var bindings = bindingResolvers();
        return Map.of("AGENT_CAPABILITY", new AgentCapabilityMetadataContributor(capabilityService, capabilityExporter, deployment,
                        connections, tenants, bindings, installationMaterials, portable, clock),
                "AGENT_SKILL_RELEASE", new AgentSkillMetadataContributor(skillService, skillExporter, capabilityService, connections,
                        tenants, bindings, installationMaterials, portable, clock),
                "AGENT_RELEASE", new AgentReleaseMetadataContributor(releaseService, releaseExporter, capabilityService, skillService,
                        tenants, bindings, installationMaterials, portable, clock));
    }

    private List<EnvironmentBindingResolver> bindingResolvers() {
        var result = new ArrayList<EnvironmentBindingResolver>();
        result.add(new io.saasforge.app.metadatarelease.adapter.binding.PermissionBindingResolver(permissionCatalog));
        result.addAll(Stream.of(BindingValue.Kind.CODE_EXECUTOR, BindingValue.Kind.MODEL_PROFILE).map(kind -> {
            var resolver = mock(EnvironmentBindingResolver.class);
            when(resolver.kind()).thenReturn(kind);
            when(resolver.resolve(any(), any(), any())).thenAnswer(call -> new ResolvedBinding(call.getArgument(2), "a".repeat(64), "b".repeat(64)));
            return resolver;
        }).toList());
        return List.copyOf(result);
    }

    private List<PortableArtifact> graph(ReleaseAccess access, NativeMetadataOwner owner) {
        String suffix = Long.toString(IdWorker.getId());
        String capabilityCode = "portable_cap_" + suffix, skillCode = "portable_skill_" + suffix, releaseCode = "portable_release_" + suffix;
        var scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(owner.appId(), owner.tenantId());
        transactions.executeWithoutResult(status -> {
            skillDefinitions.insert(AgentSkillDefinition.create(IdWorker.getId(), scope, skillCode, "Original skill author", "Original description",
                    PrincipalType.SYS_USER, access.actor().id(), clock.instant()));
            agentDefinitions.insert(AgentDefinition.create(IdWorker.getId(), scope, releaseCode, "Original release author", "Original description",
                    access.actor().id(), clock.instant()));
        });
        var artifacts = new ArrayList<PortableArtifact>();
        for (int version = 1; version <= 2; version++) {
            var base = AgentCapabilityOwnedApplicationPostgresTest.definition().specification();
            var schema = base.inputSchema();
            var specification = new AgentCapabilitySpecification(base.executionTarget(), base.inputSchema(), base.outputSchema(),
                    base.dataClassification(), base.requiredPermissions(), base.allowedPrincipalTypes(), base.allowedAuthenticationMethods(), base.audiences(),
                    base.riskLevel(), base.minimumApprovalMode(), base.idempotencyMode(), base.retryPolicyPayload(), base.costModelPayload(),
                    base.timeoutMillis() + version, base.maxInputBytes(), base.maxOutputBytes(), null);
            var content = AgentCapabilityPortableContent.from(new AgentCapabilityInstallationService.Definition(capabilityCode,
                    "Capability version " + version, AgentCapabilityKind.TOOL, specification), null);
            var contract = portable.canonicalJson(Map.of("schemaVersion", 1, "capabilityCode", capabilityCode,
                    "inputSchemaDigest", io.saasforge.agent.core.crypto.AgentCanonicalJson.sha256Hex(schema),
                    "outputSchemaDigest", io.saasforge.agent.core.crypto.AgentCanonicalJson.sha256Hex(schema)));
            var permission = permissionCatalog.findExact(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "agent:capability:read").orElseThrow();
            String permissionContract = portable.canonicalJson(Map.of("schemaVersion", 1, "resourceCode", permission.resourceCode(),
                    "actionCode", permission.actionCode(), "permissionType", permission.permissionType()));
            artifacts.add(artifact(access, owner, "AGENT_CAPABILITY", capabilityCode, version, AgentCapabilityPortableContent.encode(content), List.of(),
                    List.of(new EnvironmentRequirement("agent.capability.executor", "CODE_EXECUTOR", contract, portable.digest(contract)),
                            new EnvironmentRequirement(AgentCapabilityPortableContent.permissionKey(0), "PERMISSION", permissionContract, portable.digest(permissionContract)))));
        }
        for (int version = 1; version <= 2; version++) {
            var provider = artifacts.get(version - 1).ref();
            var content = new AgentSkillPortableContent(skillCode, "Skill version " + version, "Description " + version, "Body " + version,
                    List.of(), new AgentSkillPortableContent.Applicability(null, null, null, null), List.of(), List.of(provider));
            artifacts.add(artifact(access, owner, "AGENT_SKILL_RELEASE", skillCode, version, AgentSkillPortableContent.encode(content), List.of(provider), List.of()));
        }
        for (int version = 1; version <= 2; version++) {
            var provider = artifacts.get(version + 1).ref();
            var nativeContent = AgentReleaseOwnedApplicationPostgresTest.content();
            var content = AgentReleasePortableContent.from(new AgentReleaseInstallationService.Definition(releaseCode,
                    "Release version " + version, "Description " + version, nativeContent, List.of(), List.of()), Map.of(), Map.of(), null);
            content = new AgentReleasePortableContent(content.code(), content.name(), content.description(), content.content(), List.of(), List.of(provider));
            String contract = portable.canonicalJson(Map.of("schemaVersion", 1));
            artifacts.add(artifact(access, owner, "AGENT_RELEASE", releaseCode, version, AgentReleasePortableContent.encode(content), List.of(provider),
                    List.of(new EnvironmentRequirement("agent.release.model", "MODEL_PROFILE", contract, portable.digest(contract)))));
        }
        return List.copyOf(artifacts);
    }

    private PortableArtifact artifact(ReleaseAccess access, NativeMetadataOwner owner, String type, String code, int version,
            String payload, List<ArtifactRef> dependencies, List<EnvironmentRequirement> requirements) {
        var key = new ArtifactKey(type, owner.scope().name(), access.appCode(), owner.tenantId() == null ? null : "admin", code);
        var all = new ArrayList<>(requirements);
        if (owner.tenantId() != null) all.add(InstallationOwnerResolver.tenantRequirement(key));
        var qualified = ArtifactBindingKeys.qualifyRequirements(key, "agent-pinned-graph", Integer.toString(version), all);
        var digest = portable.artifactDigest(key, "agent-pinned-graph", Integer.toString(version), 1, payload, dependencies, qualified, List.of(), List.of());
        return new PortableArtifact(new ArtifactRef(key, "agent-pinned-graph", Integer.toString(version), digest), 1, payload, dependencies, qualified, List.of(), List.of());
    }

    private record Installation(Long id, List<PreparedArtifact> prepared) { }
    private Installation prepare(ReleaseAccess access, NativeMetadataOwner owner, List<PortableArtifact> artifacts,
            Map<String, MetadataApplicationContributor> contributors) {
        String code = "agent-pinned-" + IdWorker.getId();
        var roots = List.of(artifacts.get(4).ref(), artifacts.get(5).ref());
        var bundle = new ReleaseBundle(2, code, roots, artifacts, portable.digestValue(Map.of("schemaVersion", 2,
                "originBundleKey", code, "roots", roots, "artifacts", artifacts)));
        var received = transactions.execute(status -> receptions.receive(access, receptions.resolveOrigin(access, "agent-pinned-graph"), bundle, code, "Pinned graph"));
        jdbc.update("update metadata_release_installation set state='INSTALLING',plan_revision=1,version_no=version_no+1 where app_id=? and id=?", access.appId(), received.installationId());
        var ready = new LinkedHashMap<ArtifactRef, PreparedArtifact>();
        var tenants = new TenantBindingResolver(authentication, apps);
        var resolvers = bindingResolvers();
        for (var artifact : artifacts) {
            var bindings = new LinkedHashMap<String, BindingSnapshot>();
            for (var requirement : artifact.environmentRequirements()) {
                BindingValue value = requirement.kind().equals("TENANT") ? new BindingValue.Tenant(owner.tenantId())
                        : requirement.kind().equals("PERMISSION") ? new BindingValue.PermissionReference(BindingValue.Kind.PERMISSION,
                                new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "agent:capability:read")
                        : new BindingValue.CodeReference(BindingValue.Kind.valueOf(requirement.kind()), new NativeMetadataOwner(MetadataScope.GLOBAL, null, null),
                                requirement.kind().equals("MODEL_PROFILE") ? "planner-safe" : artifact.ref().key().resourceCode(), "f".repeat(64));
                var bindingScope = new BindingScope(access, owner, "metadata-release:binding:read");
                var bound = requirement.kind().equals("TENANT") ? tenants.resolve(bindingScope, requirement, value)
                        : resolvers.stream().filter(resolver -> resolver.kind().name().equals(requirement.kind())).findFirst().orElseThrow().resolve(bindingScope, requirement, value);
                bindings.put(requirement.logicalKey(), new BindingSnapshot(IdWorker.getId(), 1, requirement.logicalKey(), bound, portable.digestValue(bound)));
            }
            var dependencies = new LinkedHashMap<ArtifactRef, PreparedArtifact.Reference>();
            artifact.dependencies().forEach(ref -> dependencies.put(ref, ready.get(ref).reference()));
            var material = InstallationMaterial.create(IdWorker.getId(), access.appId(), access.operationTenantId(), received.installationId(), 1,
                    artifact, owner, dependencies, bindings, Map.of(), access.actor(), access.actor(), clock.instant());
            transactions.executeWithoutResult(status -> installationMaterials.create(material, MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL));
            var contributor = (MetadataContributor) contributors.get(artifact.ref().key().resourceType());
            var prepared = contributor.prepare(new InstallScope(access, received.installationId(), 1), new InstallInput(material, Optional.empty()));
            assertThat(prepared.validation().valid()).as(prepared.validation().toString()).isTrue();
            transactions.executeWithoutResult(status -> installationMaterials.recordPreparation(prepared, access.actor(), clock.instant()));
            ready.put(artifact.ref(), prepared);
        }
        return new Installation(received.installationId(), List.copyOf(ready.values()));
    }
}
