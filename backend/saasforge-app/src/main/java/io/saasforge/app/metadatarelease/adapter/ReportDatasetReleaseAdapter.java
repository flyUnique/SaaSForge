package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.metadatarelease.core.ReleaseAdmissionService;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.reporting.application.port.ReportDatasetReleasePort;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.core.routing.RouteModels.Origin;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;


import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

public class ReportDatasetReleaseAdapter implements ReportDatasetReleasePort {

    private final RouteService routes;
    private final ReleaseInstallationRepository installations;
    private final ReleaseAdmissionService admissions;
    private final BiDatasetRepository datasets;

    public ReportDatasetReleaseAdapter(RouteService routes, ReleaseInstallationRepository installations,
                                       ReleaseAdmissionService admissions, BiDatasetRepository datasets) {
        this.routes = Objects.requireNonNull(routes,"routes");
        this.installations = Objects.requireNonNull(installations, "installations");
        this.admissions = Objects.requireNonNull(admissions, "admissions");
        this.datasets = Objects.requireNonNull(datasets, "datasets");
    }

    @Override
    @Transactional(readOnly = true)
    public DatasetBinding resolve(SecurityContext context, Long routeBindingId, Long datasetVersionId) {
        requireExecutionContext(context);
        var report=routes.binding(context,routeBindingId);
        var exact=report.decision().version();
        ReleaseAccess access = new ReleaseAccess(context.appId(), context.appCode(), context.tenantId(),
                new ReleaseActor(context.actor().actorType(), context.actor().actorId(), null), context);
        if(exact.reference().origin()==Origin.NATIVE) {
            var dependency=exact.dependencies().stream().filter(d->"BI_DATASET_VERSION".equals(d.identity().resourceType()) && datasetVersionId.toString().equals(d.version()))
                    .findFirst().orElseThrow(ReportDatasetReleaseAdapter::unavailable);
            return DatasetBinding.local(datasetVersionId,dependency.digest());
        }
        Long installationId=exact.reference().preparation().installationId();
        admissions.require(access,installationId,"REPORT_VERSION",Long.valueOf(exact.version()),false);
        admissions.require(access,installationId,"BI_DATASET_VERSION",datasetVersionId,false);
        BiDatasetVersion dataset = datasets.findInstalledAggregate(
                context.appId(), installationId, datasetVersionId)
                .orElseThrow(ReportDatasetReleaseAdapter::unavailable);
        InstalledArtifact artifact = installations.findInstalled(context.appId(), installationId)
                .stream().filter(value -> "BI_DATASET_VERSION".equals(value.source().key().resourceType())
                        && datasetVersionId.equals(value.localVersionId()))
                .findFirst().orElseThrow(ReportDatasetReleaseAdapter::unavailable);
                var query = installations.findInstalled(context.appId(), installationId).stream()
                .filter(value -> "EXCHANGE_QUERY_VERSION".equals(value.source().key().resourceType())
                        && dataset.exchangeQueryVersionId().equals(value.localVersionId())
                        && artifact.preparation().planRevision() == value.preparation().planRevision())
                .findFirst().orElseThrow(ReportDatasetReleaseAdapter::unavailable);
        if (!query.preparation().installationId().equals(installationId)) throw unavailable();
        admissions.require(access, installationId, "EXCHANGE_QUERY_VERSION", query.localVersionId(), false);
        return new DatasetBinding(installationId, artifact.installedDigest());
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("REPORT_RELEASE_DATASET_UNAVAILABLE");
    }

    private static void requireExecutionContext(SecurityContext context) {
        // Workers reload current IAM permissions from the accepted task, without a browser session.
        if (context == null || context.authMethod() != AuthenticationMethod.BEARER
                || context.appId() == null || context.appId() <= 0
                || context.tenantId() == null || context.tenantId() <= 0
                || context.actor() == null
                || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() == null || context.actor().actorId() <= 0
                || !context.hasPermission(ReportingPermissionCodes.EXECUTION_RUN)) {
            throw new ReportingRuntimeException(ReportingErrorCode.FORBIDDEN, "REPORT_FORBIDDEN");
        }
    }
}
