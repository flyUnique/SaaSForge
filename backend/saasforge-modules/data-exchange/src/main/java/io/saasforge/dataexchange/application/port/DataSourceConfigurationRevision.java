package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.metadata.MetadataScope;

import java.time.Instant;
import java.util.Objects;

public record DataSourceConfigurationRevision(
        Long id,
        Long appId,
        Long dataSourceId,
        Long dataSourceVersionId,
        String dataSourceVersionDigest,
        MetadataScope metadataScope,
        Long tenantId,
        boolean currentReference,
        String connectionSnapshotJson,
        String configurationIdentityDigest,
        EncryptedSecret secret,
        Long createdBy,
        Instant createdAt,
        Instant revokedAt,
        String legacyImportReference
) {

    public DataSourceConfigurationRevision(Long id, Long appId, Long dataSourceId, Long dataSourceVersionId,
            String dataSourceVersionDigest, MetadataScope metadataScope, Long tenantId, boolean currentReference,
            String connectionSnapshotJson, String configurationIdentityDigest, EncryptedSecret secret,
            Long createdBy, Instant createdAt, Instant revokedAt) {
        this(id, appId, dataSourceId, dataSourceVersionId, dataSourceVersionDigest, metadataScope, tenantId,
                currentReference, connectionSnapshotJson, configurationIdentityDigest, secret, createdBy, createdAt,
                revokedAt, null);
    }

    public DataSourceConfigurationRevision {
        requirePositive(id, "id");
        requirePositive(appId, "appId");
        requirePositive(dataSourceId, "dataSourceId");
        requirePositive(dataSourceVersionId, "dataSourceVersionId");
        ExchangeContentDigest.requireLowercaseSha256(dataSourceVersionDigest, "dataSourceVersionDigest");
        new io.saasforge.metadata.MetadataOwner(metadataScope, appId, tenantId)
                .requireSupported(java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT));
        if (connectionSnapshotJson == null || connectionSnapshotJson.isBlank()) {
            throw new IllegalArgumentException("connectionSnapshotJson must not be blank");
        }
        ExchangeContentDigest.requireLowercaseSha256(
                configurationIdentityDigest,
                "configurationIdentityDigest"
        );
        if (legacyImportReference == null) {
            requirePositive(createdBy, "createdBy");
        } else if (createdBy != null || currentReference || secret != null || legacyImportReference.isBlank()) {
            throw new IllegalArgumentException("invalid JDBC configuration adoption source");
        }
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        if (revokedAt != null && revokedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("revokedAt must not precede createdAt");
        }
    }

    public io.saasforge.metadata.MetadataOwner owner() {
        return new io.saasforge.metadata.MetadataOwner(metadataScope, appId, tenantId);
    }

    public boolean revoked() {
        return revokedAt != null;
    }

    public DataSourceConfigurationRevision revoke(Instant at) {
        Objects.requireNonNull(at, "at must not be null");
        if (revokedAt != null) {
            return this;
        }
        return new DataSourceConfigurationRevision(
                id, appId, dataSourceId, dataSourceVersionId, dataSourceVersionDigest,
                metadataScope, tenantId, currentReference, connectionSnapshotJson,
                configurationIdentityDigest, secret, createdBy, createdAt, at, legacyImportReference
        );
    }

    private static void requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
    }
}
