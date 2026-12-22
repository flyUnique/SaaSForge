package io.saasforge.dataexchange.application.port;

import java.time.Instant;
import java.util.Optional;

public interface DataSourceConfigurationRevisionRepository {

    Optional<DataSourceConfigurationRevision> findLatestOwned(
            io.saasforge.metadata.installation.NativeMetadataOwner owner, Long versionId);

    void save(DataSourceConfigurationRevision revision);

    Optional<DataSourceConfigurationRevision> find(Long appId, Long revisionId);

    Optional<DataSourceConfigurationRevision> lock(Long appId, Long operationTenantId, Long revisionId);

    /** Metadata preparation lock, independent from the caller's runtime tenant and runtime grants. */
    Optional<DataSourceConfigurationRevision> lockOwned(
            io.saasforge.metadata.installation.NativeMetadataOwner owner, Long revisionId);

    boolean revoke(Long appId, Long revisionId, Instant revokedAt);
}
