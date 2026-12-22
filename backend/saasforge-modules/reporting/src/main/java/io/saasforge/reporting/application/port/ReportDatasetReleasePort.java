package io.saasforge.reporting.application.port;

import io.saasforge.security.SecurityContext;

/** Resolves an accepted report request's immutable dataset environment binding. */
public interface ReportDatasetReleasePort {

    DatasetBinding resolve(SecurityContext context, Long routeBindingId, Long datasetVersionId);

    record DatasetBinding(io.saasforge.metadatarelease.core.routing.RouteModels.Origin kind, Long environmentBindingRevisionId, String installedDigest,
                          Long nativeDatasetVersionId, String contentDigest) {
        public DatasetBinding(Long environmentBindingRevisionId, String installedDigest) {
            this(io.saasforge.metadatarelease.core.routing.RouteModels.Origin.PREPARED, environmentBindingRevisionId, installedDigest, null, null);
        }
        public static DatasetBinding local(Long nativeDatasetVersionId, String contentDigest) {
            return new DatasetBinding(io.saasforge.metadatarelease.core.routing.RouteModels.Origin.NATIVE, null, null, nativeDatasetVersionId, contentDigest);
        }
        public DatasetBinding {
            java.util.Objects.requireNonNull(kind);
            if (kind == io.saasforge.metadatarelease.core.routing.RouteModels.Origin.PREPARED) {
                if (environmentBindingRevisionId == null || environmentBindingRevisionId <= 0 || installedDigest == null
                        || !installedDigest.matches("[a-f0-9]{64}") || nativeDatasetVersionId != null || contentDigest != null)
                    throw new IllegalArgumentException("REPORT_DATASET_BINDING_INVALID");
            } else if (nativeDatasetVersionId == null || nativeDatasetVersionId <= 0 || contentDigest == null
                    || !contentDigest.matches("[a-f0-9]{64}") || environmentBindingRevisionId != null || installedDigest != null) {
                throw new IllegalArgumentException("REPORT_DATASET_BINDING_INVALID");
            }
        }
    }
}
