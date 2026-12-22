package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.release.BiNativeDependency;
import io.saasforge.bi.application.release.BiPortableContent;
import io.saasforge.bi.application.release.BiPublicationDisposition;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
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
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.dependencies;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.head;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.key;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.nativeHead;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.plan;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.resourceId;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.unchanged;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.validation;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.version;

/** Common protocol coordination; every content projection, state transition and validation stays owned by BI. */
abstract class AbstractBiApplicationContributor<H> implements MetadataApplicationContributor {
    private final String type;
    private final int order;
    private final Class<H> headType;

    AbstractBiApplicationContributor(String type, int order, Class<H> headType) {
        this.type = Objects.requireNonNull(type);
        this.order = order;
        this.headType = Objects.requireNonNull(headType);
    }
    public final String resourceType() { return type; }
    public final String contractVersion() { return "1"; }
    public final int lockOrder() { return order; }

    protected abstract H inspect(ReleaseAccess access, Long id);
    protected abstract void lock(ReleaseAccess access, Long id);
    protected abstract Long id(H head);
    protected abstract Long current(H head);
    protected abstract long counter(H head);
    protected abstract boolean enabled(H head);
    protected abstract BiNativeSnapshotReader.Fact prepared(ReleaseAccess access, NativeInstallationReference reference, Long versionId);
    protected abstract BiNativeSnapshotReader.Fact nativeFact(ReleaseAccess access, Long versionId);
    protected abstract boolean canReuse(ReleaseAccess access, NativeInstallationReference reference, Long versionId, List<BiNativeDependency> providers);
    protected abstract Long finalizeOwned(ReleaseAccess access, NativeInstallationReference reference, Long versionId,
            List<BiNativeDependency> providers, H expected, BiPublicationDisposition disposition, boolean replace, Long reuseVersionId);
    protected abstract void validateOwned(ReleaseAccess access, Long versionId, BiDependencySelection selection);
    protected abstract H restoreOwned(ReleaseAccess access, H expected, H previous);
    protected abstract void withdrawOwned(ReleaseAccess access, NativeInstallationReference reference, Long versionId, H expected);

    protected abstract RuntimeImpact installedImpact(ReleaseAccess access, ItemPlan plan, H before);
    protected RuntimeImpact projectedImpact(H before, H proposed) {
        return RuntimeImpact.known(RuntimeImpact.enabled(enabled(before), enabled(proposed)));
    }
    @Override public final RuntimeImpact runtimeImpact(ReleaseAccess access, ItemPlan plan) {
        if (plan.action() == Action.BLOCKED) return RuntimeImpact.unavailable();
        var before = nativeHead(plan.expectedHead(), headType);
        return plan.action().preservesHead() ? projectedImpact(before, before) : installedImpact(access, plan, before);
    }
    @Override public final RuntimeImpact restoreRuntimeImpact(ReleaseAccess access, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        return projectedImpact(nativeHead(plan.expectedCurrent(), headType), nativeHead(plan.restoreTarget(), headType));
    }

    public final ItemPlan preview(ReleaseAccess access, Long installationId, PreparedArtifact prepared,
            Map<ArtifactRef, ItemPlan> preceding) {
        authorize(access);
        var reference = candidate(prepared);
        requireInstallation(reference, installationId);
        var before = inspect(access, reference.candidate().resourceId());
        var expected = convert(key(prepared), before);
        try {
            var value = requireCandidate(access, reference);
            var selected = dependencies(prepared).stream().map(dependency -> {
                var selection = preceding.get(dependency.source());
                if (selection == null || !selection.preparation().equals(dependency)) throw conflict("DEPENDENCY_MISSING");
                if (selection.action() == Action.BLOCKED) throw conflict("DEPENDENCY_BLOCKED");
                if (selection.action().pinned()) throw conflict("CURRENT_DEPENDENCY_REQUIRED");
                return selection;
            }).toList();
            boolean reusable = selected.stream().allMatch(item -> item.reusedVersion() != null)
                    && canReuse(access, installation(reference), value.versionId(), selected.stream().map(item ->
                            new BiNativeDependency(source(item.source()), item.reusedVersion().versionId())).toList());
            var existing = reusable ? nativeFact(access, current(before)) : null;
            String digest = existing == null ? value.digest() : existing.digest();
            var reuse = existing == null ? null : new NativeVersion(reference.source(), key(prepared), existing.resourceId(), existing.versionId(),
                    new NativeMetadataRevision.Counter(existing.counter()), digest, prepared.material().dependenciesDigest(), null);
            return plan(prepared, expected, action(current(before), reusable), digest, null,
                    selected.stream().map(ItemPlan::source).toList(), reuse);
        } catch (RuntimeException failure) { return blocked(prepared, expected, failure); }
    }

    public final void revalidate(ReleaseAccess access, Long installationId, ItemPlan item) {
        authorize(access);
        requireInstallation(item.preparation(), installationId);
        requireCandidate(access, item.preparation());
    }
    public final TargetHead inspectHead(ReleaseAccess access, ItemPlan item) {
        authorize(access);
        return convert(item.key(), inspect(access, resourceId(item)));
    }
    public final TargetHead lockHead(ReleaseAccess access, ItemPlan item) {
        authorize(access);
        lock(access, resourceId(item));
        return inspectHead(access, item);
    }
    public final AppliedItem apply(ReleaseAccess access, Long installationId, ItemPlan item, TargetHead observed,
            Map<ArtifactRef, NativeVersion> selected) {
        revalidate(access, installationId, item);
        var before = inspect(access, resourceId(item));
        unchanged(convert(item.key(), before), observed);
        var providers = item.dependencies().stream().map(reference -> {
            var actual = selected.get(reference.source());
            if (actual == null || actual.versionId() == null || !actual.key().equals(key(reference))) throw conflict("DEPENDENCY_MISSING");
            return new BiNativeDependency(source(reference.source()), actual.versionId());
        }).toList();
        Long actualId = finalizeOwned(access, installation(item.preparation()), item.installedVersionId(), providers, before,
                item.action().pinned() ? BiPublicationDisposition.PINNED : BiPublicationDisposition.CURRENT, item.action() == Action.REPLACE, item.action().reusesVersion() ? item.reusedVersion().versionId() : null);
        var actual = nativeFact(access, actualId);
        return new AppliedItem(item, version(item, actual.resourceId(), actual.versionId(), actual.counter(), actual.digest(), item.dependenciesDigest()),
                observed, convert(item.key(), inspect(access, resourceId(item))));
    }
    public final ValidationReport validateFinalState(ReleaseAccess access, ApplicationView view) {
        authorize(access);
        var findings = new ArrayList<ValidationIssue>();
        var values = view.nativeVersions().values().stream().filter(value -> value.key().resourceType().equals(type)).toList();
        for (var value : values) {
            try {
                var actual = nativeFact(access, value.versionId());
                if (!actual.resourceId().equals(value.resourceId()) || !actual.code().equals(value.key().resourceCode())
                        || !actual.digest().equals(value.contentDigest())
                        || !new NativeMetadataRevision.Counter(actual.counter()).equals(value.revision())) {
                    throw conflict("NATIVE_VERSION_CHANGED");
                }
                var stable = inspect(access, value.resourceId());
                if (view.operation() == Operation.APPLY) {
                    var item = view.plans().get(value.source());
                    if (item == null) throw conflict("FINAL_PLAN_MISSING");
                    validateOwned(access, value.versionId(), item.action().pinned() ? BiDependencySelection.PINNED : BiDependencySelection.CURRENT);
                } else if (enabled(stable)) {
                    if (!Objects.equals(current(stable), value.versionId())) throw conflict("FINAL_HEAD_CHANGED");
                    validateOwned(access, value.versionId(), BiDependencySelection.CURRENT);
                }
            } catch (RuntimeException failure) {
                findings.add(new ValidationIssue("METADATA_APPLICATION_NATIVE_FINAL_STATE_INVALID", value.key().resourceCode(), "$.resources"));
            }
        }
        return validation(findings, values);
    }
    public final RevertItemPlan previewRevert(ReleaseAccess access, AppliedItem applied, TargetHead receiptFinal,
            Map<ArtifactRef, RevertItemPlan> preceding, Map<ArtifactRef, AppliedItem> packageItems) {
        authorize(access);
        var previous = nativeHead(applied.before(), headType);
        var restored = current(previous) == null ? null : nativeFact(access, current(previous));
        if (restored != null && restored.status() != BiVersionStatus.PUBLISHED && restored.status() != BiVersionStatus.ARCHIVED) {
            throw conflict("RESTORE_VERSION_UNAVAILABLE");
        }
        var providers = restored == null ? List.<io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency>of()
                : restored.dependencies();
        return new RevertItemPlan(applied, receiptFinal, applied.plan().action().preservesHead() ? receiptFinal : applied.before(), providers,
                !applied.plan().action().preservesHead() && (current(previous) == null || !enabled(previous)),
                DIGEST.of(List.of(applied.before(), providers)), List.of());
    }
    public final void revalidateRevert(ReleaseAccess access, Long installationId, RevertItemPlan item, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        requireInstallation(item.applied().plan().preparation(), installationId);
        if (!previewRevert(access, item.applied(), item.expectedCurrent(), Map.of(), java.util.Map.of()).equals(item)) throw conflict("RESTORE_CHANGED");
    }
    public final TargetHead lockRevertHead(ReleaseAccess access, RevertItemPlan item) {
        return lockHead(access, item.applied().plan());
    }
    public final AppliedItem revert(ReleaseAccess access, Long installationId, RevertItemPlan item, TargetHead observed,
            Map<ArtifactRef, NativeVersion> providers) {
        authorize(access);
        requireInstallation(item.applied().plan().preparation(), installationId);
        var before = inspect(access, resourceId(item.applied().plan()));
        unchanged(convert(item.key(), before), observed);
        var previous = nativeHead(item.applied().plan().action().preservesHead() ? observed : item.restoreTarget(), headType);
        var after = restoreOwned(access, before, previous);
        if (!item.applied().plan().action().reusesVersion()) {
            withdrawOwned(access, installation(item.applied().plan().preparation()), item.applied().nativeVersion().versionId(), after);
        }
        var restored = nativeFact(access, current(after) == null ? item.applied().nativeVersion().versionId() : current(after));
        return new AppliedItem(item.applied().plan(), version(item.applied().plan(), restored.resourceId(), restored.versionId(),
                restored.counter(), restored.digest(), DIGEST.of(item.restoredDependencies())), observed, convert(item.key(), after));
    }
    private BiNativeSnapshotReader.Fact requireCandidate(ReleaseAccess access, PreparedArtifact.Reference reference) {
        var value = prepared(access, installation(reference), reference.candidate().versionId());
        if (!value.resourceId().equals(reference.candidate().resourceId()) || !value.code().equals(reference.source().key().resourceCode())
                || !value.digest().equals(reference.candidate().contentDigest())
                || !new NativeMetadataRevision.Counter(value.counter()).equals(reference.candidate().revision())
                || value.status() != BiVersionStatus.SEALED) throw conflict("PREPARATION_CHANGED");
        return value;
    }
    protected final TargetHead convert(ResourceKey key, H value) { return head(key, id(value), counter(value), value); }
    private static NativeInstallationReference installation(PreparedArtifact.Reference reference) {
        return new NativeInstallationReference(reference.installationId(), reference.planRevision(), reference.materialDigest());
    }
    private static void requireInstallation(PreparedArtifact.Reference reference, Long installationId) {
        if (!reference.installationId().equals(installationId)) throw conflict("INSTALLATION_CHANGED");
    }
    private static BiPortableContent.Reference source(ArtifactRef reference) {
        return new BiPortableContent.Reference(reference.key().resourceType(), reference.key().resourceCode(), Integer.parseInt(reference.version()));
    }
}
