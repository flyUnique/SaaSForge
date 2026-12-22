package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.release.BiNativeApplicationService;
import io.saasforge.bi.application.release.BiDimensionInstallationService;
import io.saasforge.bi.application.release.BiNativeDependency;
import io.saasforge.bi.application.release.BiPublicationDisposition;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;

import java.util.List;
import java.util.Objects;

import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.conflict;

/** Formal Dimension application delegates all native content and state transitions to BI. */
public final class BiDimensionApplicationContributor extends AbstractBiApplicationContributor<BiNativeApplicationService.Head> {
    private final BiDimensionInstallationService service;
    private final BiSemanticRepository semantics;
    private final BiNativeSnapshotReader snapshots;

    public BiDimensionApplicationContributor(BiDimensionInstallationService service, BiDatasetRepository datasets, BiSemanticRepository semantics) {
        super("BI_DIMENSION", 2, BiNativeApplicationService.Head.class);
        this.service = Objects.requireNonNull(service);
        this.semantics = Objects.requireNonNull(semantics);
        this.snapshots = new BiNativeSnapshotReader(datasets, semantics, null, null);
    }
    protected RuntimeImpact installedImpact(ReleaseAccess access, io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan plan, BiNativeApplicationService.Head before) {
        var content = semantics.findInstalledDimensionContent(access.appId(), plan.preparation().installationId(), plan.installedVersionId())
                .orElseThrow(() -> conflict("PREPARATION_CHANGED"));
        return RuntimeImpact.known(RuntimeImpact.enabled(before.enabled(), content.parent().enabled()));
    }

    public void authorize(ReleaseAccess access) { service.authorize(access.securityContext()); }
    protected BiNativeApplicationService.Head inspect(ReleaseAccess access, Long id) { return service.inspectHead(access.securityContext(), id); }
    protected void lock(ReleaseAccess access, Long id) {
        semantics.lockDimension(access.appId(), id).orElseThrow(() -> conflict("RESOURCE_MISSING"));
    }
    protected Long id(BiNativeApplicationService.Head head) { return head.resourceId(); }
    protected Long current(BiNativeApplicationService.Head head) { return head.currentPublishedVersionId(); }
    protected long counter(BiNativeApplicationService.Head head) { return head.versionNo(); }
    protected boolean enabled(BiNativeApplicationService.Head head) { return head.enabled(); }
    protected BiNativeSnapshotReader.Fact prepared(ReleaseAccess access, NativeInstallationReference reference, Long versionId) {
        service.describePrepared(access.securityContext(), reference, versionId);
        return snapshots.dimension(access.securityContext(), versionId);
    }
    protected BiNativeSnapshotReader.Fact nativeFact(ReleaseAccess access, Long versionId) {
        return snapshots.dimension(access.securityContext(), versionId);
    }
    protected boolean canReuse(ReleaseAccess access, NativeInstallationReference reference, Long versionId, List<BiNativeDependency> providers) {
        return service.canReuse(access.securityContext(), reference, versionId, selection(providers, BiPublicationDisposition.CURRENT));
    }
    protected Long finalizeOwned(ReleaseAccess access, NativeInstallationReference reference, Long versionId,
            List<BiNativeDependency> providers, BiNativeApplicationService.Head expected, BiPublicationDisposition disposition, boolean replace, Long reuseVersionId) {
        return service.finalizeInstallation(access.securityContext(), reference, versionId, selection(providers, disposition), expected, disposition, replace, reuseVersionId)
                .version().versionId();
    }
    protected void validateOwned(ReleaseAccess access, Long versionId, BiDependencySelection selection) {
        if (!service.validateNative(access.securityContext(), versionId, selection).valid()) throw conflict("NATIVE_VALIDATION_FAILED");
    }
    protected BiNativeApplicationService.Head restoreOwned(ReleaseAccess access, BiNativeApplicationService.Head expected, BiNativeApplicationService.Head previous) {
        return service.restoreInstallation(access.securityContext(), expected, previous);
    }
    protected void withdrawOwned(ReleaseAccess access, NativeInstallationReference reference, Long versionId, BiNativeApplicationService.Head expected) {
        service.withdrawInstallation(access.securityContext(), reference, versionId, expected, "撤销跨环境应用");
    }
    private static BiDimensionInstallationService.NativeDatasetSelection selection(List<BiNativeDependency> providers,
            BiPublicationDisposition disposition) {
        if (providers.size() != 1 || !providers.getFirst().source().resourceType().equals("BI_DATASET_VERSION")) {
            throw conflict("DEPENDENCY_SET_MISMATCH");
        }
        return new BiDimensionInstallationService.NativeDatasetSelection(providers.getFirst().versionId(),
                disposition == BiPublicationDisposition.CURRENT ? BiDependencySelection.CURRENT : BiDependencySelection.PINNED);
    }
}
