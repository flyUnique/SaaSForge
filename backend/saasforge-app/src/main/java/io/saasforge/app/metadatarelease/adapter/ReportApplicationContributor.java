package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.release.BiMetadataReleaseService;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.reporting.application.release.ReportNativeApplicationService;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportDependencyType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.DIGEST;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.action;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.blocked;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.candidate;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.conflict;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.dependency;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.head;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.key;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.nativeDependency;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.nativeHead;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.plan;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.resourceId;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.unchanged;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.validation;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.version;

public final class ReportApplicationContributor implements MetadataApplicationContributor {
    private final ReportNativeApplicationService service;
    private final ReportMetadataReleaseService releases;
    private final ReportDefinitionRepository definitions;
    private final BiDatasetRepository datasets;
    private final BiSemanticRepository metrics;

    public ReportApplicationContributor(ReportNativeApplicationService service, ReportMetadataReleaseService releases,
            ReportDefinitionRepository definitions, BiMetadataReleaseService bi, BiDatasetRepository datasets, BiSemanticRepository metrics) {
        this.service = Objects.requireNonNull(service); this.releases = Objects.requireNonNull(releases);
        this.definitions = Objects.requireNonNull(definitions); this.datasets = Objects.requireNonNull(datasets);
        this.metrics = Objects.requireNonNull(metrics);
    }
    public String resourceType() { return "REPORT_VERSION"; }
    public String contractVersion() { return "4"; }
    public int lockOrder() { return 3; }
    @Override public RuntimeImpact runtimeImpact(ReleaseAccess access, ItemPlan plan) {
        if (plan.action() == Action.BLOCKED) return RuntimeImpact.unavailable();
        var before = nativeHead(plan.expectedHead(), ReportNativeApplicationService.Head.class);
        boolean proposed = plan.action().preservesHead() ? before.enabled() : releases.installedParent(
                access.securityContext(), plan.preparation().installationId(), plan.installedVersionId()).enabled();
        return RuntimeImpact.known(RuntimeImpact.enabled(before.enabled(), proposed));
    }
    @Override public RuntimeImpact restoreRuntimeImpact(ReleaseAccess access, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        return RuntimeImpact.known(RuntimeImpact.enabled(nativeHead(plan.expectedCurrent(), ReportNativeApplicationService.Head.class).enabled(),
                nativeHead(plan.restoreTarget(), ReportNativeApplicationService.Head.class).enabled()));
    }

    public void authorize(ReleaseAccess access) { service.authorize(access.securityContext()); }
    public ItemPlan preview(ReleaseAccess access, Long installationId, PreparedArtifact prepared, Map<ArtifactRef, ItemPlan> plans) {
        var reference = candidate(prepared);
        var current = service.inspect(access.securityContext(), reference.candidate().resourceId());
        var expected = convert(key(prepared), current);
        try {
            var installed = releases.verifyPrepared(access.securityContext(), installation(reference), reference.candidate().versionId());
            var nativeDependencies = new ArrayList<ReportNativeApplicationService.NativeDependency>();
            boolean allReused = true;
            for (var dep : biDependencies(installed)) {
                var selected = dependency(prepared, plans, dep.dependencyType().name(), dep.resourceId());
                if (selected.reusedVersion() == null) { allReused = false; continue; }
                var reused = selected.reusedVersion();
                nativeDependencies.add(new ReportNativeApplicationService.NativeDependency(dep.dependencyType().name(),
                        dep.resourceId(), reused.resourceId(), reused.versionId(), reused.contentDigest(),
                        io.saasforge.reporting.application.compilation.ReportDependencySelections.Selection.PINNED));
            }
            boolean reusable = allReused && service.canReuse(access.securityContext(), installation(reference), installed.id(), nativeDependencies);
            var reused = reusable ? service.describeVersion(access.securityContext(), current.currentPublishedVersionId()) : null;
            String semantic = reused == null ? installed.currentDefinitionContentDigest() : reused.currentDefinitionContentDigest();
            var nativeVersion = reused == null ? null : new NativeVersion(reference.source(), key(prepared), reused.reportDefinitionId(), reused.id(),
                    new NativeMetadataRevision.Counter(reused.versionNo()), semantic, prepared.material().dependenciesDigest(), null);
            return plan(prepared, expected, action(current.currentPublishedVersionId(), reusable), semantic, null, List.of(), nativeVersion);
        } catch (RuntimeException failure) { return blocked(prepared, expected, failure); }
    }
    public void revalidate(ReleaseAccess access, Long installationId, ItemPlan plan) {
        var installed = releases.verifyPrepared(access.securityContext(), installation(plan.preparation()), plan.installedVersionId());
        if (!installed.reportDefinitionId().equals(resourceId(plan))
                || !installed.installedDigest().equals(plan.preparation().candidate().contentDigest())) throw conflict("PREPARATION_CHANGED");
    }
    public TargetHead inspectHead(ReleaseAccess access, ItemPlan plan) {
        return convert(plan.key(), service.inspect(access.securityContext(), resourceId(plan)));
    }
    public TargetHead lockHead(ReleaseAccess access, ItemPlan plan) {
        definitions.findByIdForUpdate(access.appId(), resourceId(plan)).orElseThrow(() -> conflict("RESOURCE_MISSING"));
        return inspectHead(access, plan);
    }
    public AppliedItem apply(ReleaseAccess access, Long installationId, ItemPlan plan, TargetHead observedHead, Map<ArtifactRef, NativeVersion> dependencies) {
        var installed = releases.verifyPrepared(access.securityContext(), installation(plan.preparation()), plan.installedVersionId());
        var selected = biDependencies(installed).stream().map(dep -> {
            var nativeVersion = nativeDependency(plan, dependencies, dep.dependencyType().name(), dep.resourceId());
            return new ReportNativeApplicationService.NativeDependency(dep.dependencyType().name(), dep.resourceId(),
                    nativeVersion.resourceId(), nativeVersion.versionId(), nativeVersion.contentDigest(),
                    io.saasforge.reporting.application.compilation.ReportDependencySelections.Selection.PINNED);
        }).toList();
        var expected = service.inspect(access.securityContext(), resourceId(plan));
        unchanged(convert(plan.key(), expected), observedHead);
        var result = service.finalizeInstallation(access.securityContext(), installation(plan.preparation()), plan.installedVersionId(), selected, expected, plan.action().pinned() ? io.saasforge.reporting.application.release.ReportPublicationDisposition.PINNED
                : io.saasforge.reporting.application.release.ReportPublicationDisposition.CURRENT,
                plan.action().reusesVersion() ? plan.reusedVersion().versionId() : null, plan.action() == Action.REPLACE);
        var value = result.version();
        return new AppliedItem(plan, version(plan, value.reportDefinitionId(), value.id(), value.versionNo(),
                value.currentDefinitionContentDigest(), plan.dependenciesDigest()), convert(plan.key(), result.before()), convert(plan.key(), result.after()));
    }
    public ValidationReport validateFinalState(ReleaseAccess access, ApplicationView view) {
        authorize(access);
        var issues = new ArrayList<ValidationIssue>();
        for (var value : view.nativeVersions().values()) {
            if (!value.key().resourceType().equals(resourceType())) continue;
            var exact = service.describeVersion(access.securityContext(), value.versionId());
            if (!value.resourceId().equals(exact.reportDefinitionId())
                    || !value.contentDigest().equals(exact.currentDefinitionContentDigest())
                    || !new NativeMetadataRevision.Counter(exact.versionNo()).equals(value.revision())) {
                issues.add(new ValidationIssue("METADATA_APPLICATION_NATIVE_VERSION_CHANGED", value.key().resourceCode(), "$.resources"));
                continue;
            }
            var parent = service.inspect(access.securityContext(), value.resourceId());
            if (view.operation() == io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY) {
                var plan = view.plans().get(value.source());
                if (plan == null || (exact.status() != ReportVersionStatus.PUBLISHED && exact.status() != ReportVersionStatus.ARCHIVED)
                        || !plan.action().pinned()
                        && (!value.versionId().equals(parent.currentPublishedVersionId()) || exact.status() != ReportVersionStatus.PUBLISHED)) {
                    issues.add(new ValidationIssue("REPORT_NATIVE_FINAL_HEAD_INVALID", value.key().resourceCode(), "$.resources"));
                    continue;
                }
                service.validatePublication(access.securityContext(), value.versionId(), plan.action().pinned()
                        ? io.saasforge.reporting.application.release.ReportPublicationDisposition.PINNED
                        : io.saasforge.reporting.application.release.ReportPublicationDisposition.CURRENT);
            } else if (parent.enabled()) service.validatePublication(access.securityContext(), parent.currentPublishedVersionId(),
                    io.saasforge.reporting.application.release.ReportPublicationDisposition.CURRENT);
        }
        return validation(issues, view.nativeVersions().values().stream().filter(value -> value.key().resourceType().equals(resourceType())).toList());
    }
    public RevertItemPlan previewRevert(ReleaseAccess access, AppliedItem applied, TargetHead receiptFinalHead, Map<ArtifactRef, RevertItemPlan> preceding, Map<ArtifactRef, AppliedItem> packageItems) {
        authorize(access);
        var previous = nativeHead(applied.before(), ReportNativeApplicationService.Head.class);
        var restored = new ArrayList<NativeDependency>();
        if (previous.currentPublishedVersionId() != null) {
            var prior = service.describeVersion(access.securityContext(), previous.currentPublishedVersionId());
            if (prior.status() != ReportVersionStatus.ARCHIVED && prior.status() != ReportVersionStatus.PUBLISHED)
                throw conflict("RESTORE_VERSION_UNAVAILABLE");
            var selections = service.describeSelections(access.securityContext(), prior.id());
            for (var dep : biDependencies(prior)) {
                boolean dataset = dep.dependencyType() == ReportDependencyType.BI_DATASET_VERSION;
                Long resourceId; String resourceCode; String digest; NativeMetadataRevision revision;
                if (dataset) {
                    var actual = datasets.findPinnedAggregate(access.appId(), dep.resourceId()).orElseThrow();
                    var parent = datasets.find(access.appId(), actual.datasetId()).orElseThrow();
                    resourceId = actual.datasetId(); resourceCode = parent.code(); digest = actual.contentDigest();
                    revision = new NativeMetadataRevision.Counter(actual.versionNo());
                } else {
                    var actual = metrics.findPinnedMetric(access.appId(), dep.resourceId()).orElseThrow();
                    var parent = metrics.findMetric(access.appId(), actual.metricId()).orElseThrow();
                    var owner = datasets.find(access.appId(), actual.datasetId()).orElseThrow();
                    resourceId = actual.metricId(); resourceCode = owner.code() + "." + parent.code(); digest = actual.contentDigest();
                    revision = new NativeMetadataRevision.Counter(actual.versionNo());
                }
                if (!digest.equals(dep.contentDigest())) throw conflict("RESTORE_DEPENDENCY_CHANGED");
                restored.add(new NativeDependency(new ResourceKey(dep.dependencyType().name(), applied.plan().key().owner(), resourceCode),
                        resourceId, dep.resourceId(), revision, digest, selections.selections().get(
                                new io.saasforge.reporting.application.compilation.ReportDependencySelections.Reference(
                                        dep.dependencyType(), dep.resourceId())) == io.saasforge.reporting.application.compilation.ReportDependencySelections.Selection.CURRENT));
            }
        }
        return new RevertItemPlan(applied, receiptFinalHead, applied.plan().action().preservesHead() ? receiptFinalHead : applied.before(), restored,
                !applied.plan().action().preservesHead() && (previous.currentPublishedVersionId() == null || !previous.enabled()),
                DIGEST.of(List.of(applied.before(), restored)), List.of());
    }
    public void revalidateRevert(ReleaseAccess access, Long installationId, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        if (!previewRevert(access, plan.applied(), plan.expectedCurrent(), Map.of(), java.util.Map.of()).equals(plan)) throw conflict("RESTORE_CHANGED");
    }
    public TargetHead lockRevertHead(ReleaseAccess access, RevertItemPlan plan) { return lockHead(access, plan.applied().plan()); }
    public AppliedItem revert(ReleaseAccess access, Long installationId, RevertItemPlan plan, TargetHead observedHead, Map<ArtifactRef, NativeVersion> dependencies) {
        var current = service.inspect(access.securityContext(), resourceId(plan.applied().plan()));
        unchanged(convert(plan.key(), current), observedHead);
        service.restore(access.securityContext(), current, nativeHead(plan.applied().plan().action().preservesHead() ? observedHead : plan.restoreTarget(), ReportNativeApplicationService.Head.class));
        var after = service.inspect(access.securityContext(), current.definitionId());
        if (!plan.applied().plan().action().reusesVersion()) {
            service.withdrawInstallation(access.securityContext(), installation(plan.applied().plan().preparation()),
                    plan.applied().nativeVersion().versionId(), after, "撤销跨环境应用");
        }
        var actual = service.describeVersion(access.securityContext(), after.currentPublishedVersionId() == null
                ? plan.applied().nativeVersion().versionId() : after.currentPublishedVersionId());
        return new AppliedItem(plan.applied().plan(), version(plan.applied().plan(), actual.reportDefinitionId(), actual.id(),
                actual.versionNo(), actual.currentDefinitionContentDigest(), DIGEST.of(plan.restoredDependencies())),
                observedHead, convert(plan.key(), after));
    }
    private static NativeInstallationReference installation(PreparedArtifact.Reference prepared) {
        return new NativeInstallationReference(prepared.installationId(), prepared.planRevision(), prepared.materialDigest());
    }

    private static List<ReportDependency> biDependencies(ReportVersion version) {
        return version.dependencies().stream().filter(d -> d.dependencyType() == ReportDependencyType.BI_DATASET_VERSION
                || d.dependencyType() == ReportDependencyType.BI_METRIC_VERSION).toList();
    }
    private static TargetHead convert(ResourceKey key, ReportNativeApplicationService.Head value) {
        return head(key, value.definitionId(), value.versionNo(), value);
    }
}
