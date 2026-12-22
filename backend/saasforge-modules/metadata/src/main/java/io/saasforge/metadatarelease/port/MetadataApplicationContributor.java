package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ValidationReport;

import java.util.Map;
import io.saasforge.metadatarelease.core.application.RuntimeImpact;

/** Owned-module publication; probes precede locks, finalizers and final-state checks perform database work only. */
public interface MetadataApplicationContributor {
    String resourceType();
    String contractVersion();
    int lockOrder();
    void authorize(ReleaseAccess access);
    ItemPlan preview(ReleaseAccess access, Long installationId, PreparedArtifact prepared, Map<ArtifactRef, ItemPlan> precedingPlans);
    /**
     * Pure database/immutable-registry facts from owned state and installation intent. No external probes or IO.
     * The coordinator seals them outside a transaction and checks them again after all native heads are locked.
     * lockHead/lockRevertHead must also hold native locks for any mutable inherited facts used here.
     */
    default RuntimeImpact runtimeImpact(ReleaseAccess access, ItemPlan plan) { return RuntimeImpact.unavailable(); }
    default RuntimeImpact restoreRuntimeImpact(ReleaseAccess access, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) { return RuntimeImpact.unavailable(); }
    void revalidate(ReleaseAccess access, Long installationId, ItemPlan plan);
    TargetHead inspectHead(ReleaseAccess access, ItemPlan plan);
    TargetHead lockHead(ReleaseAccess access, ItemPlan plan);
    /**
     * The map contains all previously applied items in the package, including unrelated resources.
     * Resolve only this item's declared dependencies by exact ArtifactRef; never require the whole map to be empty.
     */
    AppliedItem apply(ReleaseAccess access, Long installationId, ItemPlan plan, TargetHead observedHead, Map<ArtifactRef, NativeVersion> precedingVersions);
    ValidationReport validateFinalState(ReleaseAccess access, ApplicationView finalState);
    /** All package items are trusted immutable application receipts, including consumers not planned yet.
     * They may qualify preview admission only; actual mutations must still reject live native references.
     */
    RevertItemPlan previewRevert(ReleaseAccess access, AppliedItem applied, TargetHead receiptFinalHead,
            Map<ArtifactRef, RevertItemPlan> precedingPlans, Map<ArtifactRef, AppliedItem> packageItems);
    /** Full independently sealed package plans are available before any native mutation. */
    void revalidateRevert(ReleaseAccess access, Long installationId, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans);
    TargetHead lockRevertHead(ReleaseAccess access, RevertItemPlan plan);
    /** Previously restored native items; unrelated package resources remain present and must be ignored. */
    AppliedItem revert(ReleaseAccess access, Long installationId, RevertItemPlan plan, TargetHead observedHead,
            Map<ArtifactRef, NativeVersion> precedingVersions);
}
