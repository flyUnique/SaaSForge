package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.bi.application.release.BiNativeApplicationService;
import io.saasforge.bi.application.release.BiMetadataReleaseService;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.bi.domain.version.BiVersionStatus;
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
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;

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
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.installation;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.key;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.nativeDependency;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.nativeHead;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.plan;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.resourceId;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.unchanged;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.validation;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.version;

public final class BiDatasetApplicationContributor implements MetadataApplicationContributor {
    private final BiNativeApplicationService service;
    private final BiMetadataReleaseService releases;
    private final BiDatasetRepository datasets;
    private final ExchangeQueryRepository queries;

    public BiDatasetApplicationContributor(BiNativeApplicationService service, BiMetadataReleaseService releases,
            BiDatasetRepository datasets, ExchangeQueryRepository queries) {
        this.service = Objects.requireNonNull(service); this.releases = Objects.requireNonNull(releases);
        this.datasets = Objects.requireNonNull(datasets); this.queries = Objects.requireNonNull(queries);
    }
    public String resourceType() { return "BI_DATASET_VERSION"; }
    public String contractVersion() { return "3"; }
    public int lockOrder() { return 1; }
    @Override public RuntimeImpact runtimeImpact(ReleaseAccess access, ItemPlan plan) {
        if (plan.action() == Action.BLOCKED) return RuntimeImpact.unavailable();
        var before = nativeHead(plan.expectedHead(), BiNativeApplicationService.Head.class);
        boolean proposed = plan.action().preservesHead() ? before.enabled() : releases.installedDatasetContent(
                access.securityContext(), plan.preparation().installationId(), plan.installedVersionId()).parent().enabled();
        return RuntimeImpact.known(RuntimeImpact.enabled(before.enabled(), proposed));
    }
    @Override public RuntimeImpact restoreRuntimeImpact(ReleaseAccess access, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        return RuntimeImpact.known(RuntimeImpact.enabled(nativeHead(plan.expectedCurrent(), BiNativeApplicationService.Head.class).enabled(),
                nativeHead(plan.restoreTarget(), BiNativeApplicationService.Head.class).enabled()));
    }

    public void authorize(ReleaseAccess access) { service.authorizeDataset(access.securityContext()); }

    public ItemPlan preview(ReleaseAccess access, Long installationId, PreparedArtifact prepared, Map<ArtifactRef, ItemPlan> plans) {
        var reference = candidate(prepared);
        var current = service.inspectDataset(access.securityContext(), reference.candidate().resourceId());
        var expected = convert(key(prepared), current);
        try {
            var installed = releases.verifyDataset(access.securityContext(), installationId, reference.candidate().versionId());
            var selected = dependency(prepared, plans, "EXCHANGE_QUERY_VERSION", installed.exchangeQueryVersionId());
            boolean reusable = selected.reusedVersion() != null && service.canReuseDataset(access.securityContext(), installationId,
                    installed.versionId(), selected.reusedVersion().versionId());
            var reused = reusable ? datasets.findPinnedAggregate(access.appId(), current.currentPublishedVersionId()).orElseThrow() : null;
            String semantic = reused == null ? installed.contentDigest() : reused.contentDigest();
            var nativeVersion = reused == null ? null : new NativeVersion(reference.source(), key(prepared), reused.datasetId(),
                    reused.versionId(), new NativeMetadataRevision.Counter(reused.versionNo()), semantic, prepared.material().dependenciesDigest(), null);
            return plan(prepared, expected, action(current.currentPublishedVersionId(), reusable), semantic, null,
                    List.of(selected.source()), nativeVersion);
        } catch (RuntimeException failure) { return blocked(prepared, expected, failure); }
    }
    public void revalidate(ReleaseAccess access, Long installationId, ItemPlan plan) {
        var installed = releases.verifyDataset(access.securityContext(), installationId, plan.installedVersionId());
        if (!installed.datasetId().equals(resourceId(plan)) || !installed.contentDigest().equals(plan.preparation().candidate().contentDigest()))
            throw conflict("PREPARATION_CHANGED");
    }
    public TargetHead inspectHead(ReleaseAccess access, ItemPlan plan) {
        return convert(plan.key(), service.inspectDataset(access.securityContext(), resourceId(plan)));
    }
    public TargetHead lockHead(ReleaseAccess access, ItemPlan plan) {
        datasets.lock(access.appId(), resourceId(plan)).orElseThrow(() -> conflict("RESOURCE_MISSING"));
        return inspectHead(access, plan);
    }
    public AppliedItem apply(ReleaseAccess access, Long installationId, ItemPlan plan, TargetHead observedHead, Map<ArtifactRef, NativeVersion> dependencies) {
        var installed = releases.verifyDataset(access.securityContext(), installationId, plan.installedVersionId());
        var selected = nativeDependency(plan, dependencies, "EXCHANGE_QUERY_VERSION", installed.exchangeQueryVersionId());
        var expected = service.inspectDataset(access.securityContext(), resourceId(plan));
        unchanged(convert(plan.key(), expected), observedHead);
        var result = service.finalizeDataset(access.securityContext(),
                installation(plan.preparation()),
                plan.installedVersionId(), selected.versionId(), io.saasforge.bi.application.common.BiDependencySelection.CURRENT,
                expected, io.saasforge.bi.application.release.BiPublicationDisposition.CURRENT, plan.action() == Action.REPLACE, plan.action().reusesVersion() ? plan.reusedVersion().versionId() : null);
        var value = result.version();
        var nativeVersion = version(plan, value.datasetId(), value.versionId(), value.versionNo(), value.contentDigest(), plan.dependenciesDigest());
        return new AppliedItem(plan, nativeVersion, convert(plan.key(), result.before()), convert(plan.key(), result.after()));
    }
    public ValidationReport validateFinalState(ReleaseAccess access, ApplicationView view) {
        authorize(access);
        var issues = new ArrayList<ValidationIssue>();
        for (var value : view.nativeVersions().values()) {
            if (!value.key().resourceType().equals(resourceType())) continue;
            var exact = datasets.findPinnedAggregate(access.appId(), value.versionId());
            if (exact.isEmpty() || !exact.get().datasetId().equals(value.resourceId())
                    || !exact.get().contentDigest().equals(value.contentDigest())
                    || !exact.get().contentDigest().equals(exact.get().recalculateContentDigest())
                    || !new NativeMetadataRevision.Counter(exact.get().versionNo()).equals(value.revision())) {
                issues.add(new ValidationIssue("METADATA_APPLICATION_NATIVE_VERSION_CHANGED", value.key().resourceCode(), "$.resources"));
                continue;
            }
            var stable = service.inspectDataset(access.securityContext(), value.resourceId());
            if (view.operation() == io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation.APPLY) {
                var plan = view.plans().get(value.source());
                if (plan == null) throw conflict("FINAL_PLAN_MISSING");
                var selection = plan.action().pinned() ? io.saasforge.bi.application.common.BiDependencySelection.PINNED
                        : io.saasforge.bi.application.common.BiDependencySelection.CURRENT;
                service.validateDatasetVersion(access.securityContext(), value.versionId(), selection);
                continue;
            }
            if (!stable.enabled()) continue;
            var active = datasets.findPinnedAggregate(access.appId(), stable.currentPublishedVersionId()).orElseThrow();
            service.validateDatasetVersion(access.securityContext(), active.versionId(), io.saasforge.bi.application.common.BiDependencySelection.CURRENT);
        }
        return validation(issues, view.nativeVersions().values().stream().filter(v -> v.key().resourceType().equals(resourceType())).toList());
    }
    public RevertItemPlan previewRevert(ReleaseAccess access, AppliedItem applied, TargetHead receiptFinalHead, Map<ArtifactRef, RevertItemPlan> preceding, Map<ArtifactRef, AppliedItem> packageItems) {
        authorize(access);
        var before = nativeHead(applied.before(), BiNativeApplicationService.Head.class);
        var restored = new ArrayList<NativeDependency>();
        if (before.currentPublishedVersionId() != null) {
            var prior = datasets.findPinnedAggregate(access.appId(), before.currentPublishedVersionId()).orElseThrow(() -> conflict("RESTORE_VERSION_MISSING"));
            if (prior.status() != BiVersionStatus.ARCHIVED && prior.status() != BiVersionStatus.PUBLISHED)
                throw conflict("RESTORE_VERSION_UNAVAILABLE");
            var priorDependency = queries.findAppSharedVersion(access.appId(), prior.exchangeQueryVersionId()).orElseThrow(() -> conflict("RESTORE_DEPENDENCY_MISSING"));
            var parent = queries.findAppShared(access.appId(), priorDependency.queryId()).orElseThrow();
            restored.add(new NativeDependency(new ResourceKey("EXCHANGE_QUERY_VERSION", applied.plan().key().owner(), parent.queryCode()),
                    priorDependency.queryId(), priorDependency.versionId(), new NativeMetadataRevision.StateDigest(DIGEST.of(priorDependency)), priorDependency.contentDigest(), true));
        }
        return new RevertItemPlan(applied, receiptFinalHead, applied.plan().action().preservesHead() ? receiptFinalHead : applied.before(), restored,
                !applied.plan().action().preservesHead() && (before.currentPublishedVersionId() == null || !before.enabled()),
                DIGEST.of(List.of(applied.before(), restored)), List.of());
    }
    public void revalidateRevert(ReleaseAccess access, Long installationId, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        var fresh = previewRevert(access, plan.applied(), plan.expectedCurrent(), Map.of(), java.util.Map.of());
        if (!fresh.equals(plan)) throw conflict("RESTORE_CHANGED");
    }
    public TargetHead lockRevertHead(ReleaseAccess access, RevertItemPlan plan) { return lockHead(access, plan.applied().plan()); }
    public AppliedItem revert(ReleaseAccess access, Long installationId, RevertItemPlan plan, TargetHead observedHead, Map<ArtifactRef, NativeVersion> dependencies) {
        var current = service.inspectDataset(access.securityContext(), resourceId(plan.applied().plan()));
        unchanged(convert(plan.key(), current), observedHead);
        var previous = nativeHead(plan.applied().plan().action().preservesHead() ? observedHead : plan.restoreTarget(), BiNativeApplicationService.Head.class);
        service.restoreDataset(access.securityContext(), current, previous);
        var after = service.inspectDataset(access.securityContext(), current.resourceId());
        if (!plan.applied().plan().action().reusesVersion()) {
            service.withdrawDataset(access.securityContext(), installation(plan.applied().plan().preparation()),
                    plan.applied().nativeVersion().versionId(), after, "撤销跨环境应用");
        }
        Long versionId = after.currentPublishedVersionId() == null ? plan.applied().nativeVersion().versionId() : after.currentPublishedVersionId();
        var actual = datasets.findPinnedAggregate(access.appId(), versionId).orElseThrow();
        return new AppliedItem(plan.applied().plan(), version(plan.applied().plan(), actual.datasetId(), actual.versionId(),
                actual.versionNo(), actual.contentDigest(), DIGEST.of(plan.restoredDependencies())), observedHead, convert(plan.key(), after));
    }
    private static TargetHead convert(ResourceKey key, BiNativeApplicationService.Head value) {
        return head(key, value.resourceId(), value.versionNo(), value);
    }
}
