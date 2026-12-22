package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;

public interface DataSourceConfigurationSnapshotPort {

    CapturedConfiguration capture(ExchangeDataSourceVersion version, SecretContext context);

    /** Validates the frozen snapshot, its connection identity, current hard limits and live-reference drift. */
    void verifySnapshot(
            ExchangeDataSourceVersion version,
            SecretContext context,
            DataSourceConfigurationRevision revision
    );

    default boolean managed(ExchangeDataSourceVersion version) { return false; }

    default CapturedConfiguration captureManaged(ExchangeDataSourceVersion version, String inheritedJdbcUrl) {
        throw new IllegalStateException("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
    }

    default JdbcManagedCredentialPort.Target managedTarget(ExchangeDataSourceVersion version, SecretContext context,
            DataSourceConfigurationRevision revision) {
        throw new IllegalStateException("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
    }

    default String managedJdbcUrl(ExchangeDataSourceVersion version, DataSourceConfigurationRevision revision) {
        throw new IllegalStateException("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
    }

    record CapturedConfiguration(
            boolean currentReference,
            String connectionSnapshotJson,
            String configurationIdentityDigest,
            EncryptedSecret secret
    ) {
    }
}
