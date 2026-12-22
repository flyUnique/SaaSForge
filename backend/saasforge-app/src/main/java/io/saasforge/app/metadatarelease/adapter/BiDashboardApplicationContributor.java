package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.release.BiDashboardInstallationService;
import io.saasforge.bi.application.release.BiNativeDependency;
import io.saasforge.bi.application.release.BiPublicationDisposition;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;

import java.util.List;
import java.util.Objects;

import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.conflict;

/** Formal Dashboard application delegates all native content and state transitions to BI. */
public final class BiDashboardApplicationContributor extends AbstractBiApplicationContributor<BiDashboardInstallationService.Head> {
    private final BiDashboardInstallationService service;
    private final BiDashboardRepository dashboards;
    private final BiNativeSnapshotReader snapshots;

    public BiDashboardApplicationContributor(BiDashboardInstallationService service, BiDatasetRepository datasets, BiSemanticRepository semantics, BiChartRepository charts, BiDashboardRepository dashboards) {
        super("BI_DASHBOARD", 4, BiDashboardInstallationService.Head.class);
        this.service = Objects.requireNonNull(service);
        this.dashboards = Objects.requireNonNull(dashboards);
        this.snapshots = new BiNativeSnapshotReader(datasets, semantics, charts, dashboards);
    }
    protected RuntimeImpact installedImpact(ReleaseAccess access, io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan plan, BiDashboardInstallationService.Head before) {
        var content = dashboards.findInstalledContent(access.appId(), plan.preparation().installationId(), plan.installedVersionId())
                .orElseThrow(() -> conflict("PREPARATION_CHANGED"));
        return impact(before, content.parent().enabled(), content.isDefault());
    }
    protected RuntimeImpact projectedImpact(BiDashboardInstallationService.Head before, BiDashboardInstallationService.Head proposed) {
        return impact(before, proposed.enabled(), proposed.isDefault());
    }
    private static RuntimeImpact impact(BiDashboardInstallationService.Head before, boolean enabled, boolean isDefault) {
        return RuntimeImpact.known(RuntimeImpact.enabled(before.enabled(), enabled),
                new RuntimeImpact.Effect(RuntimeImpact.Field.DEFAULT_NAVIGATION,
                        new RuntimeImpact.BooleanValue(before.isDefault()), new RuntimeImpact.BooleanValue(isDefault)));
    }

    public void authorize(ReleaseAccess access) { service.authorize(access.securityContext()); }
    protected BiDashboardInstallationService.Head inspect(ReleaseAccess access, Long id) { return service.inspectHead(access.securityContext(), id); }
    protected void lock(ReleaseAccess access, Long id) {
        dashboards.lock(access.appId(), id).orElseThrow(() -> conflict("RESOURCE_MISSING"));
    }
    protected Long id(BiDashboardInstallationService.Head head) { return head.resourceId(); }
    protected Long current(BiDashboardInstallationService.Head head) { return head.currentPublishedVersionId(); }
    protected long counter(BiDashboardInstallationService.Head head) { return head.versionNo(); }
    protected boolean enabled(BiDashboardInstallationService.Head head) { return head.enabled(); }
    protected BiNativeSnapshotReader.Fact prepared(ReleaseAccess access, NativeInstallationReference reference, Long versionId) {
        service.describePrepared(access.securityContext(), reference, versionId);
        return snapshots.dashboard(access.securityContext(), versionId);
    }
    protected BiNativeSnapshotReader.Fact nativeFact(ReleaseAccess access, Long versionId) {
        return snapshots.dashboard(access.securityContext(), versionId);
    }
    protected boolean canReuse(ReleaseAccess access, NativeInstallationReference reference, Long versionId, List<BiNativeDependency> providers) {
        return service.canReuse(access.securityContext(), reference, versionId, providers);
    }
    protected Long finalizeOwned(ReleaseAccess access, NativeInstallationReference reference, Long versionId,
            List<BiNativeDependency> providers, BiDashboardInstallationService.Head expected, BiPublicationDisposition disposition, boolean replace, Long reuseVersionId) {
        return service.finalizeInstallation(access.securityContext(), reference, versionId, providers, expected, disposition, replace, reuseVersionId)
                .version().versionId();
    }
    protected void validateOwned(ReleaseAccess access, Long versionId, BiDependencySelection selection) {
        if (!service.validateNative(access.securityContext(), versionId, selection).valid()) throw conflict("NATIVE_VALIDATION_FAILED");
    }
    protected BiDashboardInstallationService.Head restoreOwned(ReleaseAccess access, BiDashboardInstallationService.Head expected, BiDashboardInstallationService.Head previous) {
        return service.restoreInstallation(access.securityContext(), expected, previous);
    }
    protected void withdrawOwned(ReleaseAccess access, NativeInstallationReference reference, Long versionId, BiDashboardInstallationService.Head expected) {
        service.withdrawInstallation(access.securityContext(), reference, versionId, expected, "撤销跨环境应用");
    }
}
