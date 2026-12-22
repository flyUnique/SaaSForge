package io.saasforge.reporting.application.port;

import io.saasforge.security.SecurityContext;

public interface ReportBiReadPort {
    ReportCatalogPage<ReportDatasetContract> pagePublishedDatasets(
            SecurityContext context, String keyword, int offset, int limit);

    ReportCatalogPage<ReportMetricContract> pagePublishedMetrics(
            SecurityContext context, Long datasetId, String keyword, int offset, int limit);

    ReportDatasetContract resolveDatasetForCompilation(
            SecurityContext context,
            Long datasetVersionId,
            ReportDependencyResolutionMode mode);

    ReportMetricContract resolveMetricForCompilation(
            SecurityContext context,
            Long metricId,
            Long metricVersionId,
            ReportDependencyResolutionMode mode);

    ReportDatasetContract verifyDatasetVersionForExecution(
            SecurityContext context,
            Long datasetVersionId);

    ReportMetricContract verifyMetricVersionForExecution(
            SecurityContext context,
            Long metricVersionId);

    default ReportDatasetContract verifyDatasetVersionForInstallation(
            SecurityContext context,
            Long bindingId,
            Long datasetVersionId,
            boolean validationOnly
    ) {
        throw new IllegalStateException("REPORT_RELEASE_BI_ACCESS_UNAVAILABLE");
    }

    default ReportMetricContract verifyMetricVersionForInstallation(
            SecurityContext context,
            Long bindingId,
            Long metricVersionId,
            boolean validationOnly
    ) {
        throw new IllegalStateException("REPORT_RELEASE_BI_ACCESS_UNAVAILABLE");
    }

    ReportDatasetLoadResult loadPinnedDataset(
            SecurityContext context,
            ReportDatasetLoadRequest request);
}
