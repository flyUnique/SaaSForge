package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiReleaseAccessPort;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.release.ExchangeInstallationRuntimeBindingService;
import io.saasforge.dataexchange.application.port.SqlConnectionBinding;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.dataexchange.application.port.ExchangeReleaseAccessPort;
import io.saasforge.metadatarelease.core.ReleaseAdmissionService;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.reporting.application.port.ReportReleaseAccessPort;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

public class ReportingReleaseAccessAdapter
        implements ExchangeReleaseAccessPort, BiReleaseAccessPort, ReportReleaseAccessPort {

    private final ReleaseAdmissionService admissions;
    private final ReleaseInstallationRepository installations;
    private final ExchangeQueryRepository queries;
    private final ExchangeInstallationRuntimeBindingService queryBindings;
    private final BiDatasetRepository datasets;
    private final BiSemanticRepository semantics;
    private final ReportVersionRepository reports;

    public ReportingReleaseAccessAdapter(
            ReleaseAdmissionService admissions,
            ReleaseInstallationRepository installations,
            ExchangeQueryRepository queries,
            ExchangeInstallationRuntimeBindingService queryBindings,
            BiDatasetRepository datasets,
            BiSemanticRepository semantics,
            ReportVersionRepository reports
    ) {
        this.admissions = Objects.requireNonNull(admissions, "admissions");
        this.installations = Objects.requireNonNull(installations, "installations");
        this.queries = Objects.requireNonNull(queries, "queries");
        this.queryBindings = Objects.requireNonNull(queryBindings, "queryBindings");
        this.datasets = Objects.requireNonNull(datasets, "datasets");
        this.semantics = Objects.requireNonNull(semantics, "semantics");
        this.reports = Objects.requireNonNull(reports, "reports");
    }

    @Override
    @Transactional(readOnly = true)
    public SqlConnectionBinding requireAllowed(
            SecurityContext context,
            Long bindingId,
            Long versionId,
            boolean validationOnly
    ) {
        admissions.require(access(context), bindingId, "EXCHANGE_QUERY_VERSION", versionId, validationOnly);
        var version = queries.findAppSharedVersion(context.appId(), versionId)
                .or(() -> queries.findVersionForManagement(context.appId(), context.tenantId(), versionId))
                .orElseThrow(() -> failure("EXCHANGE_RELEASE_QUERY_UNAVAILABLE"));
        if (!version.isExecutableWhenPinned()) throw failure("EXCHANGE_RELEASE_QUERY_UNAVAILABLE");
        var prepared = installations.findInstalled(context.appId(), bindingId).stream()
                .filter(value -> "EXCHANGE_QUERY_VERSION".equals(value.source().key().resourceType()) && versionId.equals(value.localVersionId()))
                .findFirst().orElseThrow(() -> failure("EXCHANGE_RELEASE_QUERY_NOT_INSTALLED")).preparation();
        return queryBindings.resolve(context, new NativeInstallationReference(prepared.installationId(), prepared.planRevision(), prepared.materialDigest()), versionId);
    }

    @Override
    @Transactional(readOnly = true)
    public void requireAllowed(
            SecurityContext context,
            Long bindingId,
            String resourceType,
            Long versionId,
            boolean validationOnly
    ) {
        if (ReportMetadataReleaseService.RESOURCE_TYPE.equals(resourceType)) {
            admissions.require(
                    access(context), bindingId, ReportVersionMetadataContributor.RESOURCE_TYPE,
                    versionId, validationOnly);
            if (reports.findInstalled(context.appId(), bindingId, versionId).isEmpty()) {
                throw failure("REPORT_RELEASE_VERSION_NOT_INSTALLED");
            }
            return;
        }
        if (!PublishedBiReadService.DATASET_RESOURCE_TYPE.equals(resourceType)
                && !PublishedBiReadService.METRIC_RESOURCE_TYPE.equals(resourceType)) {
            throw failure("BI_RELEASE_RESOURCE_TYPE_UNSUPPORTED");
        }
        admissions.require(access(context), bindingId, resourceType, versionId, validationOnly);
        boolean installed = switch (resourceType) {
            case PublishedBiReadService.DATASET_RESOURCE_TYPE -> datasets.findInstalledAggregate(
                    context.appId(), bindingId, versionId).isPresent();
            case PublishedBiReadService.METRIC_RESOURCE_TYPE -> semantics.findInstalledMetric(
                    context.appId(), bindingId, versionId).isPresent();
            default -> false;
        };
        if (!installed) {
            throw failure("BI_RELEASE_VERSION_NOT_INSTALLED");
        }
    }

    private static ReleaseAccess access(SecurityContext context) {
        Objects.requireNonNull(context, "context");
        return new ReleaseAccess(
                context.appId(), context.appCode(), context.tenantId(),
                new ReleaseActor(
                        context.actor().actorType(),
                        context.actor().actorId(),
                        null),
                context);
    }

    private static IllegalStateException failure(String code) {
        return new IllegalStateException(code);
    }
}
