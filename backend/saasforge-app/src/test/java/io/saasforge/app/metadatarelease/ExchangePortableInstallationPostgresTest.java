package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.ExchangeInstallationWorkbookAdapter;
import io.saasforge.app.metadatarelease.adapter.ExchangeMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.ExchangePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.ExchangeReleaseServices;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.release.ExchangeCandidateReview;
import io.saasforge.dataexchange.application.release.ExchangeInstallationApprovalService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer;
import io.saasforge.dataexchange.application.release.ExchangeInstallationPreparationService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationReuseService;
import io.saasforge.dataexchange.application.release.ExchangeInstallationValidationService;
import io.saasforge.dataexchange.application.release.ExchangePortableContent;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataRevertPlanner;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.PreparationState;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ExchangePortableInstallationPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired ExchangeInstallationPreparationService preparations;
    @Autowired ExchangeInstallationValidationService validation;
    @Autowired ExchangeInstallationReuseService reuse;
    @Autowired ExchangeInstallationCandidateRepository candidates;
    @Autowired ExchangeInstallationFinalizer finalizer;
    @Autowired ExchangeInstallationApprovalService approvals;
    @Autowired ExchangePortableArtifactExporter exporter;
    @Autowired ExchangeInstallationWorkbookAdapter workbooks;
    @Autowired ExchangeTemplateRepository templates;
    @Autowired ImportHandlerRegistry handlers;
    @Autowired MetadataOwnerAuthorizationPort owners;
    @Autowired ObjectMapper mapper;
    @Autowired List<ExchangeMetadataContributor> nativeContributors;
    private final PortableArtifactJson json = new PortableArtifactJson();

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void completeThreeTypeContributorsPrepareReviewPublishSameCandidatesAndWithdrawAtomically(long appId) {
        var caller = context(appId);
        var access = access(appId);
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.APP, appId, null), new NativeMetadataOwner(MetadataScope.TENANT, appId, 1L))) {
            long installationId = IdWorker.getId();
            String prefix = "PORTABLE_" + IdWorker.getId();
            var config = targetConfiguration(appId, owner, prefix);
            var source = new ExchangePortableContent.DataSource(new ExchangePortableContent.Parent(prefix + "_SOURCE", false), 17,
                    ExchangeConfigSource.ONLINE, "POSTGRESQL", TenantIsolationMode.TENANT_DEDICATED, "{}");
            var sourceKey = key(appId, owner, "EXCHANGE_DATA_SOURCE", source.parent().resourceCode());
            var requirements = new ArrayList<EnvironmentRequirement>();
            if (owner.tenantId() != null) requirements.add(InstallationOwnerResolver.tenantRequirement(sourceKey));
            String configurationKey = exporter.configurationKey(sourceKey);
            String configContract = json.canonicalJson(Map.of("databaseType", "POSTGRESQL"));
            requirements.add(new EnvironmentRequirement(configurationKey, "EXCHANGE_DATA_SOURCE", configContract, json.digest(configContract)));
            var sourceArtifact = artifact(sourceKey, 17, source, List.of(), requirements);
            var query = new ExchangePortableContent.Query(new ExchangePortableContent.Parent(prefix + "_QUERY", false), 13, ExchangeConfigSource.ONLINE,
                    "select cast(3 as integer) as count", QueryDataScope.PLATFORM, "{}", "[{\"name\":\"count\",\"type\":\"integer\",\"sensitive\":true}]", null,
                    reference(sourceKey, 17), 117, 23);
            var queryKey = key(appId, owner, "EXCHANGE_QUERY_VERSION", query.parent().resourceCode());
            var queryArtifact = artifact(queryKey, 13, query, List.of(sourceArtifact.ref()), tenantRequirements(queryKey));
            var template = new ExchangePortableContent.Template(new ExchangePortableContent.Parent(prefix + "_TEMPLATE", false), 19,
                    ExchangeDirection.EXPORT, ExchangeConfigSource.ONLINE, ExchangeProcessingMode.DIRECT_WRITE, null,
                    reference(queryKey, 13), null, null, null, "{}", 1117, 37);
            var templateKey = key(appId, owner, "EXCHANGE_TEMPLATE", template.parent().resourceCode());
            var templateArtifact = artifact(templateKey, 19, template, List.of(queryArtifact.ref()), tenantRequirements(templateKey));
            var scope = new InstallScope(access, installationId, 4, access.actor());
            var contributors = List.of("EXCHANGE_DATA_SOURCE", "EXCHANGE_QUERY_VERSION", "EXCHANGE_TEMPLATE").stream()
                    .map(type -> nativeContributors.stream().filter(value -> type.equals(value.resourceType())).findFirst().orElseThrow()).toList();
            var artifacts = List.of(sourceArtifact, queryArtifact, templateArtifact);
            var prepared = new LinkedHashMap<ArtifactRef, PreparedArtifact>();
            var materials = new ArrayList<InstallationMaterial>();
            for (int index = 0; index < contributors.size(); index++) {
                var artifact = artifacts.get(index);
                var bindings = new LinkedHashMap<String, BindingSnapshot>();
                for (var requirement : artifact.environmentRequirements()) bindings.put(requirement.logicalKey(), binding(requirement.logicalKey(),
                        requirement.kind().equals("TENANT") ? new BindingValue.Tenant(owner.tenantId()) : config));
                var dependencies = new LinkedHashMap<ArtifactRef, PreparedArtifact.Reference>();
                artifact.dependencies().forEach(ref -> dependencies.put(ref, prepared.get(ref).reference()));
                var material = InstallationMaterial.create(IdWorker.getId(), appId, 1L, installationId, 4, artifact, owner,
                        dependencies, bindings, Map.of(), access.actor(), access.actor(), Instant.now());
                materials.add(material);
                var candidate = contributors.get(index).prepare(scope, new InstallInput(material, Optional.empty()));
                assertThat(candidate.state(Instant.now())).isEqualTo(PreparationState.APPROVAL_REQUIRED);
                assertThat(contributors.get(index).verify(scope, candidate).valid()).isTrue();
                var ref = ExchangeMetadataContributor.nativeReference(access, candidate.reference());
                var nativeCandidate = candidates.find(ref).orElseThrow();
                assertThat(finalizer.inspect(caller, ref).currentPublishedVersionId()).isNull();
                approvals.submitCandidate(caller, ref, nativeCandidate.subjectDigest());
                approvals.recordCandidateDecision(caller, ref, nativeCandidate.subjectDigest(), new ExchangeInstallationApprovalService.DecisionRequest(
                        ExchangeCandidateReview.Outcome.APPROVED, true, "Whole contributor target review"));
                var approved = contributors.get(index).prepare(scope, new InstallInput(material, Optional.of(candidate)));
                assertThat(approved.candidate()).isEqualTo(candidate.candidate());
                assertThat(approved.state(Instant.now())).isEqualTo(PreparationState.READY);
                prepared.put(artifact.ref(), approved);
            }
            var plans = new LinkedHashMap<ArtifactRef, ItemPlan>();
            for (int index = 0; index < contributors.size(); index++) {
                var plan = contributors.get(index).preview(access, installationId, prepared.get(artifacts.get(index).ref()), Map.copyOf(plans));
                assertThat(plan.action()).isEqualTo(Action.PUBLISH);
                contributors.get(index).revalidate(access, installationId, plan);
                plans.put(plan.source(), plan);
            }
            var applied = new ArrayList<AppliedItem>();
            var actual = new LinkedHashMap<ArtifactRef, NativeVersion>();
            transactions.executeWithoutResult(status -> {
                var locked = new LinkedHashMap<ArtifactRef, io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead>();
                for (int index = 0; index < contributors.size(); index++) {
                    var plan = plans.get(artifacts.get(index).ref());
                    locked.put(plan.source(), contributors.get(index).lockHead(access, plan));
                }
                for (int index = 0; index < contributors.size(); index++) {
                    var plan = plans.get(artifacts.get(index).ref());
                    var observed = locked.get(plan.source());
                    var result = contributors.get(index).apply(access, installationId, plan, observed, Map.copyOf(actual));
                    assertThat(result.nativeVersion().versionId()).isEqualTo(plan.installedVersionId());
                    assertThat(candidates.find(ExchangeMetadataContributor.nativeReference(access, plan.preparation())).orElseThrow().status())
                            .isEqualTo(ExchangeVersionStatus.PUBLISHED);
                    actual.put(plan.source(), result.nativeVersion());
                    applied.add(result);
                }
                var heads = new LinkedHashMap<io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey,
                        io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead>();
                for (int index = 0; index < contributors.size(); index++) {
                    var plan = plans.get(artifacts.get(index).ref());
                    heads.put(plan.key(), contributors.get(index).inspectHead(access, plan));
                }
                var view = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView(
                        io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY, plans, Map.of(), actual, heads);
                contributors.forEach(contributor -> assertThat(contributor.validateFinalState(access, view).valid()).isTrue());
            });
            long reuseInstallation = IdWorker.getId();
            var reuseScope = new InstallScope(access, reuseInstallation, 4, access.actor());
            var reusePrepared = new LinkedHashMap<ArtifactRef, PreparedArtifact>();
            var reusePlans = new LinkedHashMap<ArtifactRef, ItemPlan>();
            for (int index = 0; index < contributors.size(); index++) {
                var artifact = artifacts.get(index);
                var dependencies = new LinkedHashMap<ArtifactRef, PreparedArtifact.Reference>();
                artifact.dependencies().forEach(ref -> dependencies.put(ref, reusePrepared.get(ref).reference()));
                var material = InstallationMaterial.create(IdWorker.getId(), appId, 1L, reuseInstallation, 4, artifact, owner,
                        dependencies, materials.get(index).bindings(), Map.of(), access.actor(), access.actor(), Instant.now());
                var reused = contributors.get(index).prepare(reuseScope, new InstallInput(material, Optional.empty()));
                assertThat(reused.state(Instant.now())).isEqualTo(PreparationState.READY);
                reusePrepared.put(artifact.ref(), reused);
                var plan = contributors.get(index).preview(access, reuseInstallation, reused, Map.copyOf(reusePlans));
                assertThat(plan.action()).isEqualTo(Action.REUSE);
                reusePlans.put(plan.source(), plan);
            }
            var reuseApplied = new LinkedHashMap<ArtifactRef, AppliedItem>();
            transactions.executeWithoutResult(status -> {
                var versions = new LinkedHashMap<ArtifactRef, NativeVersion>();
                for (int index = 0; index < contributors.size(); index++) {
                    var plan = reusePlans.get(artifacts.get(index).ref());
                    var item = contributors.get(index).apply(access, reuseInstallation, plan, contributors.get(index).lockHead(access, plan), Map.copyOf(versions));
                    assertThat(item.nativeVersion().versionId()).isEqualTo(applied.get(index).nativeVersion().versionId());
                    assertThat(item.before()).isEqualTo(item.after());
                    reuseApplied.put(item.plan().source(), item); versions.put(item.plan().source(), item.nativeVersion());
                }
            });
            var reuseReverts = new LinkedHashMap<ArtifactRef, RevertItemPlan>();
            for (int index = 0; index < contributors.size(); index++) {
                var item = reuseApplied.get(artifacts.get(index).ref());
                var plan = contributors.get(index).previewRevert(access, item, item.after(), Map.copyOf(reuseReverts), Map.copyOf(reuseApplied));
                reuseReverts.put(plan.source(), plan);
                assertThat(contributors.get(index).restoreRuntimeImpact(access, plan, Map.copyOf(reuseReverts)))
                        .isEqualTo(io.saasforge.metadatarelease.core.application.RuntimeImpact.known(
                                io.saasforge.metadatarelease.core.application.RuntimeImpact.enabled(false, false)));
                assertThat(candidates.findRestorationValidation(ExchangeMetadataContributor.nativeReference(access, plan.applied().plan().preparation()),
                        plan.restorationDigest())).isEmpty();
            }
            transactions.executeWithoutResult(status -> {
                var versions = new LinkedHashMap<ArtifactRef, NativeVersion>();
                for (var plan : new MetadataRevertPlanner().order(List.copyOf(reuseReverts.values()))) {
                    var contributor = contributors.stream().filter(value -> value.resourceType().equals(plan.key().resourceType())).findFirst().orElseThrow();
                    var item = contributor.revert(access, reuseInstallation, plan, contributor.lockRevertHead(access, plan), Map.copyOf(versions));
                    assertThat(item.before()).isEqualTo(item.after()); versions.put(plan.source(), item.nativeVersion());
                }
            });
            var restore = new ArrayList<RevertItemPlan>();
            for (int index = 0; index < contributors.size(); index++) restore.add(contributors.get(index).previewRevert(access,
                    applied.get(index), applied.get(index).after(), Map.of(), java.util.Map.of()));
            restore.forEach(plan -> contributors.stream().filter(value -> value.resourceType().equals(plan.key().resourceType())).findFirst().orElseThrow()
                    .revalidateRevert(access, installationId, plan, java.util.Map.of()));
            transactions.executeWithoutResult(status -> {
                var restored = new LinkedHashMap<ArtifactRef, NativeVersion>();
                for (var plan : new MetadataRevertPlanner().order(restore)) {
                    var contributor = contributors.stream().filter(value -> value.resourceType().equals(plan.key().resourceType())).findFirst().orElseThrow();
                    var result = contributor.revert(access, installationId, plan, contributor.lockRevertHead(access, plan), Map.copyOf(restored));
                    assertThat(((io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead) result.after()).stateDigest())
                            .isEqualTo(((io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead) plan.restoreTarget()).stateDigest());
                    restored.put(plan.source(), result.nativeVersion());
                }
            });
        }
    }

    private BindingValue.DataSource targetConfiguration(long appId, NativeMetadataOwner owner, String prefix) {
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var sourceId = IdWorker.getId(); var versionId = IdWorker.getId();
        var scope = owner.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT;
        var parent = ExchangeDataSource.create(sourceId, appId, prefix + "_CONFIG", scope, owner.tenantId(), now);
        var draft = ExchangeDataSourceVersion.draft(versionId, sourceId, 1, ExchangeConfigSource.ONLINE, "POSTGRESQL", CredentialMode.CONFIG_REF,
                "saasforge.data-exchange.sources.current", "{}", "{}", TenantIsolationMode.TENANT_DEDICATED, 1L, now);
        var pending = draft.submit(1L, now); var published = pending.approveByPrivilegedReviewer(1L, now);
        transactions.executeWithoutResult(status -> {
            sources.saveDataSource(appId, parent); sources.createVersion(appId, draft);
            assertThat(sources.transitionVersion(appId, pending, ExchangeVersionStatus.DRAFT, draft.contentDigest())).isTrue();
            assertThat(sources.transitionVersion(appId, published, ExchangeVersionStatus.PENDING_REVIEW, draft.contentDigest())).isTrue();
            if (owner.tenantId() == null) sources.saveGrant(new ExchangeDataSourceTenantGrant(IdWorker.getId(), sourceId, 1L, 1L, now));
        });
        return new BindingValue.DataSource(versionId, configurations.capture(context(appId), versionId));
    }
    private ArtifactKey key(long app, NativeMetadataOwner owner, String type, String code) {
        return new ArtifactKey(type, owner.scope().name(), context(app).appCode(), owner.tenantId() == null ? null : context(app).tenantContext().tenantCode(), code);
    }
    private List<EnvironmentRequirement> tenantRequirements(ArtifactKey key) {
        return key.metadataScope().equals("TENANT") ? List.of(InstallationOwnerResolver.tenantRequirement(key)) : List.of();
    }
    private ExchangePortableContent.Reference reference(ArtifactKey key, int ordinal) {
        return new ExchangePortableContent.Reference(key.resourceType(), key.metadataScope(), key.tenantCode(), key.resourceCode(), ordinal);
    }
    private PortableArtifact artifact(ArtifactKey key, int ordinal, Object content, List<ArtifactRef> dependencies, List<EnvironmentRequirement> requirements) {
        String payload = json.canonicalJson(content); String version = Integer.toString(ordinal);
        var ordered = requirements.stream().sorted(java.util.Comparator.comparing(EnvironmentRequirement::logicalKey)).toList();
        var digest = json.artifactDigest(key, "portable-source", version, 1, payload, dependencies, ordered, List.of(), List.of());
        return new PortableArtifact(new ArtifactRef(key, "portable-source", version, digest), 1, payload, dependencies, ordered, List.of(), List.of());
    }
    private BindingSnapshot binding(String key, BindingValue value) {
        String digest = json.digestValue(List.of(key, value));
        return new BindingSnapshot(IdWorker.getId(), 1, key, new ResolvedBinding(value, "native-fixture", digest), digest);
    }
}
