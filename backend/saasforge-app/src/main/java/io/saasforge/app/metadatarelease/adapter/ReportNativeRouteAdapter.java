package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.metadatarelease.core.application.MetadataApplicationDigest;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;

import io.saasforge.app.metadatarelease.adapter.ReportNativeRouteSnapshot.Dependency;

import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.compilation.ReportDependencySnapshotIdentity;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.formula.ReportFunctionRegistry;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Captures native immutable versions; authorization is rechecked for every executing tenant. */
public final class ReportNativeRouteAdapter {
    private final ReportDefinitionRepository definitions;
    private final ReportVersionRepository versions;
    private final ReportVersionDependencyRepository dependencies;
    private final BiDatasetRepository datasets;
    private final BiSemanticRepository metrics;
    private final ExchangeQueryRepository queries;
    private final PublishedExchangeQueryReadService queryRead;
    private final ReportBiReadPort biRead;
    private final ReportFunctionRegistry functions;
    private final ReportRendererCatalog renderers;
    private final MetadataApplicationDigest digest = new MetadataApplicationDigest();

    public ReportNativeRouteAdapter(ReportDefinitionRepository definitions, ReportVersionRepository versions,
                                      ReportVersionDependencyRepository dependencies, BiDatasetRepository datasets,
                                      BiSemanticRepository metrics, ExchangeQueryRepository queries,
                                      PublishedExchangeQueryReadService queryRead, ReportBiReadPort biRead,
                                      ReportFunctionRegistry functions, ReportRendererCatalog renderers) {
        this.definitions = Objects.requireNonNull(definitions);
        this.versions = Objects.requireNonNull(versions);
        this.dependencies = Objects.requireNonNull(dependencies);
        this.datasets = Objects.requireNonNull(datasets);
        this.metrics = Objects.requireNonNull(metrics);
        this.queries = Objects.requireNonNull(queries);
        this.queryRead = Objects.requireNonNull(queryRead);
        this.biRead = Objects.requireNonNull(biRead);
        this.functions = Objects.requireNonNull(functions);
        this.renderers = Objects.requireNonNull(renderers);
    }

    public ReportNativeRouteSnapshot capture(ReleaseAccess access, String reportCode) {
        authorize(access);
        var definition = definitions.findByCode(access.appId(), reportCode).filter(value -> value.canExecute())
                .orElseThrow(ReportNativeRouteAdapter::unavailable);
        var reference = snapshot(access, definition.currentPublishedVersionId());
        verify(access, reportCode, reference, true);
        return reference;
    }

    public void verify(ReleaseAccess access, String reportCode, ReportNativeRouteSnapshot reference, boolean requireCurrentHead) {
        authorize(access);
        if (requireCurrentHead) lock(access, reference);
        var version = version(access, reference.reportVersionId());
        var definition = definitions.findById(access.appId(), version.reportDefinitionId())
                .filter(value -> value.enabled() && reportCode.equals(value.code())).orElseThrow(ReportNativeRouteAdapter::unavailable);
        if (requireCurrentHead && (!reference.reportVersionId().equals(definition.currentPublishedVersionId())
                || version.status() != ReportVersionStatus.PUBLISHED)) throw changed();
        var actual = snapshot(access, reference.reportVersionId());
        if (!sameContent(reference, actual)
                || requireCurrentHead && !reference.expectedResourceStates().equals(actual.expectedResourceStates())) throw changed();
    }

    public void verifyPinned(ReleaseAccess access, ReportNativeRouteSnapshot reference) {
        authorize(access);
        if (!sameContent(reference, snapshot(access, reference.reportVersionId()))) throw changed();
    }

    private static boolean sameContent(ReportNativeRouteSnapshot expected, ReportNativeRouteSnapshot actual) {
        return expected.reportVersionId().equals(actual.reportVersionId())
                && expected.contentDigest().equals(actual.contentDigest())
                && expected.dependenciesDigest().equals(actual.dependenciesDigest())
                && expected.dependencySnapshot().equals(actual.dependencySnapshot());
    }

    ReportNativeRouteSnapshot snapshot(ReleaseAccess access, Long reportVersionId) {
        var version = version(access, reportVersionId);
        var definition = definitions.findById(access.appId(), version.reportDefinitionId())
                .filter(value -> value.enabled()).orElseThrow(ReportNativeRouteAdapter::unavailable);
        List<ReportDependency> direct = ReportDependencySnapshotIdentity.persistedIdentities(
                dependencies.findByVersion(access.appId(), reportVersionId));
        if (direct.size() > 1000 || version.compiledPlan() == null
                || !direct.equals(ReportDependencySnapshotIdentity.persistedIdentities(
                        version.compiledPlan().dependencies()))) throw changed();
        Map<String, Dependency> closure = new LinkedHashMap<>();
        Map<String, Long> states = new LinkedHashMap<>();
        states.put("REPORT:" + definition.id(), definition.versionNo());
        for (ReportDependency dependency : direct) {
            switch (dependency.dependencyType()) {
                case BI_DATASET_VERSION -> {
                    var contract = biRead.verifyDatasetVersionForExecution(access.securityContext(), dependency.resourceId());
                    requireContract(dependency, contract.contentDigest(), contract.revisionNo());
                    dataset(access, dependency.resourceId(), closure, states);
                }
                case BI_METRIC_VERSION -> {
                    var contract = biRead.verifyMetricVersionForExecution(access.securityContext(), dependency.resourceId());
                    requireContract(dependency, contract.contentDigest(), contract.revisionNo());
                    var metric = metrics.findPinnedMetric(access.appId(), dependency.resourceId()).orElseThrow(ReportNativeRouteAdapter::unavailable);
                    var head = metrics.findMetric(access.appId(), metric.metricId()).orElseThrow(ReportNativeRouteAdapter::unavailable);
                    put(closure, new Dependency("BI_METRIC_VERSION", head.code(), head.id(), metric.versionId(), metric.contentDigest(), ReportNativeRouteSnapshot.ConfigurationOrigin.NONE, null, null, null, null));
                    states.put("METRIC:" + head.id(), head.versionNo());
                    states.put("METRIC_VERSION:" + metric.versionId(), metric.versionNo());
                    dataset(access, metric.datasetVersionId(), closure, states);
                }
                case REPORT_FUNCTION -> {
                    var function = functions.require(dependency.resourceKey());
                    if (!Objects.equals(function.version(), dependency.version())
                            || !Objects.equals(function.contentDigest(), dependency.contentDigest())) throw changed();
                }
                case REPORT_RENDERER -> {
                    if (!renderers.matchesContract(dependency.resourceKey(), dependency.version(),
                            dependency.contentDigest())) throw changed();
                }
            }
        }
        List<Dependency> snapshot = closure.values().stream().sorted(Comparator.comparing(Dependency::resourceType)
                .thenComparing(Dependency::versionId)).toList();
        return new ReportNativeRouteSnapshot(reportVersionId,
                version.currentDefinitionContentDigest(), digest.of(Map.of("plan", version.compiledPlanDigest(),
                "direct", direct, "closure", snapshot)), snapshot, states);
    }

    private void dataset(ReleaseAccess access, Long versionId, Map<String, Dependency> closure, Map<String, Long> states) {
        if (closure.containsKey("BI_DATASET_VERSION:" + versionId)) return;
        var contract = biRead.verifyDatasetVersionForExecution(access.securityContext(), versionId);
        var dataset = datasets.findPinnedAggregate(access.appId(), versionId).orElseThrow(ReportNativeRouteAdapter::unavailable);
        if (!Objects.equals(contract.contentDigest(), dataset.contentDigest())) throw changed();
        var head = datasets.find(access.appId(), dataset.datasetId()).orElseThrow(ReportNativeRouteAdapter::unavailable);
        put(closure, new Dependency("BI_DATASET_VERSION", head.code(), head.id(), dataset.versionId(), dataset.contentDigest(), ReportNativeRouteSnapshot.ConfigurationOrigin.NONE, null, null, null, null));
        states.put("DATASET:" + head.id(), head.versionNo());
        states.put("DATASET_VERSION:" + dataset.versionId(), dataset.versionNo());
        var query = queryRead.resolveExecutionStamp(access.securityContext(), dataset.exchangeQueryVersionId());
        // The native data-source version owns immutable configuration. A target binding,
        // when explicitly returned by its authority, supplies a separately versioned configuration.
        var configurationOrigin=query.configRevisionId()==null ? ReportNativeRouteSnapshot.ConfigurationOrigin.NATIVE_VERSION
                : ReportNativeRouteSnapshot.ConfigurationOrigin.CONFIGURATION_BINDING;
        if (!dataset.exchangeQueryDigest().equals(query.queryVersionDigest())
                || !dataset.exchangeDataSourceVersionId().equals(query.dataSourceVersionId())
                || !dataset.exchangeDataSourceDigest().equals(query.dataSourceVersionDigest())) throw changed();
        var queryHead = queries.findAppShared(access.appId(), query.queryId()).orElseThrow(ReportNativeRouteAdapter::unavailable);
        put(closure, new Dependency("EXCHANGE_QUERY_VERSION", queryHead.queryCode(), query.queryId(), query.queryVersionId(),
                query.queryVersionDigest(), configurationOrigin, query.dataSourceVersionId(), query.dataSourceVersionDigest(), query.configRevisionId(), query.bindingDigest()));
        states.put("QUERY:" + query.queryId(), queryHead.stateVersion());
        states.put("QUERY_VERSION:" + query.queryVersionId(), query.queryStateVersion());
    }

    private void lock(ReleaseAccess access, ReportNativeRouteSnapshot reference) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("METADATA_ROUTE_NATIVE_TRANSACTION_REQUIRED");
        // Same order as formal application and normal reference writers; no external SQL probes here.
        lockType(reference, "EXCHANGE_QUERY_VERSION", id -> queries.lockPlatform(access.appId(), id).orElseThrow(ReportNativeRouteAdapter::unavailable));
        lockType(reference, "BI_DATASET_VERSION", id -> datasets.lock(access.appId(), id).orElseThrow(ReportNativeRouteAdapter::unavailable));
        lockType(reference, "BI_METRIC_VERSION", id -> metrics.lockMetric(access.appId(), id).orElseThrow(ReportNativeRouteAdapter::unavailable));
        var report = version(access, reference.reportVersionId());
        definitions.findByIdForUpdate(access.appId(), report.reportDefinitionId()).orElseThrow(ReportNativeRouteAdapter::unavailable);
    }

    private static void lockType(ReportNativeRouteSnapshot reference, String type, java.util.function.Consumer<Long> lock) {
        reference.dependencySnapshot().stream().filter(value -> type.equals(value.resourceType()))
                .map(Dependency::resourceId).distinct().sorted().forEach(lock);
    }

    private ReportVersion version(ReleaseAccess access, Long id) {
        return versions.findById(access.appId(), id).filter(value -> access.appId().equals(value.appId())
                && (value.status() == ReportVersionStatus.PUBLISHED || value.status() == ReportVersionStatus.ARCHIVED))
                .orElseThrow(ReportNativeRouteAdapter::unavailable);
    }

    private static void requireContract(ReportDependency dependency, String contentDigest, int revisionNo) {
        if (!Objects.equals(contentDigest, dependency.contentDigest())
                || !Integer.toString(revisionNo).equals(dependency.version())) throw changed();
    }

    private static void put(Map<String, Dependency> closure, Dependency dependency) {
        var previous = closure.putIfAbsent(dependency.resourceType() + ":" + dependency.versionId(), dependency);
        if (previous != null && !previous.equals(dependency) || closure.size() > 1000) throw changed();
    }

    private static void authorize(ReleaseAccess access) {
        var context = access.securityContext();
        // Background execution restores current IAM, without requiring a browser session.
        if (context.authMethod() != AuthenticationMethod.BEARER || context.actor() == null
                || context.actor().actorType() != PrincipalType.SYS_USER
                || !context.hasPermission(ReportingPermissionCodes.EXECUTION_RUN))
            throw new ApplicationException(ErrorType.FORBIDDEN, "REPORT_FORBIDDEN", "Report execution permission is required");
    }

    private static ApplicationException unavailable() { return conflict("METADATA_ROUTE_NATIVE_UNAVAILABLE"); }
    private static ApplicationException changed() { return conflict("METADATA_ROUTE_NATIVE_CHANGED"); }
    private static ApplicationException conflict(String code) { return new ApplicationException(ErrorType.CONFLICT, code, code); }
}
