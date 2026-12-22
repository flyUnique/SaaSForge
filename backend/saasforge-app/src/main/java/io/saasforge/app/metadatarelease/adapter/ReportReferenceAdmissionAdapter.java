package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportReferenceAdmissionPort;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;
import java.util.TreeMap;

/** Same stable-resource lock order as formal application; no external query or configuration probe. */
public final class ReportReferenceAdmissionAdapter implements ReportReferenceAdmissionPort {
    private final ExchangeQueryRepository queries;
    private final BiDatasetRepository datasets;
    private final BiSemanticRepository metrics;
    private final ReportDefinitionRepository definitions;
    private final ReportVersionRepository versions;
    private final ReportBiReadPort bi;
    public ReportReferenceAdmissionAdapter(ExchangeQueryRepository queries, BiDatasetRepository datasets,
            BiSemanticRepository metrics, ReportDefinitionRepository definitions, ReportVersionRepository versions, ReportBiReadPort bi) {
        this.queries = queries; this.datasets = datasets; this.metrics = metrics; this.definitions = definitions;
        this.versions = versions; this.bi = bi;
    }
    public void lockAndVerify(SecurityContext context, Long versionId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw MetadataApplicationSupport.conflict("TRANSACTION_REQUIRED");
        var version = versions.findForRuntime(context.appId(), versionId).orElseThrow(() -> MetadataApplicationSupport.conflict("RESOURCE_MISSING"));
        // Installed bindings use their own immutable installation admission and remain independent of native heads.
        if (version.status() == ReportVersionStatus.SEALED) return;
        Map<Long, BiDatasetVersion> datasetVersions = new TreeMap<>();
        Map<Long, BiMetricVersion> metricVersions = new TreeMap<>();
        for (var dependency : version.dependencies()) {
            switch (dependency.dependencyType()) {
                case BI_DATASET_VERSION -> {
                    var dataset = datasets.findPinnedAggregate(context.appId(), dependency.resourceId()).orElseThrow();
                    datasetVersions.put(dataset.versionId(), dataset);
                }
                case BI_METRIC_VERSION -> {
                    var metric = metrics.findPinnedMetric(context.appId(), dependency.resourceId()).orElseThrow();
                    metricVersions.put(metric.versionId(), metric);
                    var dataset = datasets.findPinnedAggregate(context.appId(), metric.datasetVersionId()).orElseThrow();
                    datasetVersions.put(dataset.versionId(), dataset);
                }
                default -> { }
            }
        }
        datasetVersions.values().stream().map(BiDatasetVersion::exchangeQueryId).distinct().sorted()
                .forEach(id -> queries.lockPlatform(context.appId(), id).orElseThrow());
        datasetVersions.values().stream().map(BiDatasetVersion::datasetId).distinct().sorted()
                .forEach(id -> datasets.lock(context.appId(), id).orElseThrow());
        metricVersions.values().stream().map(BiMetricVersion::metricId).distinct().sorted()
                .forEach(id -> metrics.lockMetric(context.appId(), id).orElseThrow());
        var stable = definitions.findByIdForUpdate(context.appId(), version.reportDefinitionId()).orElseThrow();
        var current = versions.findById(context.appId(), versionId).orElseThrow();
        if (!stable.enabled() || (current.status() != ReportVersionStatus.PUBLISHED && current.status() != ReportVersionStatus.ARCHIVED))
            throw MetadataApplicationSupport.conflict("REFERENCE_UNAVAILABLE");
        datasetVersions.keySet().forEach(id -> bi.verifyDatasetVersionForExecution(context, id));
        metricVersions.keySet().forEach(id -> bi.verifyMetricVersionForExecution(context, id));
    }
}
