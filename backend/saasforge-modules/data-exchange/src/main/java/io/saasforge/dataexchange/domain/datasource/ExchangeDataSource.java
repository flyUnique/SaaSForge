package io.saasforge.dataexchange.domain.datasource;

import io.saasforge.metadata.MetadataScope;

import java.time.Instant;
import java.util.Objects;

public record ExchangeDataSource(
        Long dataSourceId,
        Long appId,
        String dataSourceCode,
        MetadataScope scope,
        Long tenantId,
        Long currentPublishedVersionId,
        boolean enabled,
        Instant createdAt,
        Instant updatedAt,
        long stateVersion
) {

    public ExchangeDataSource(
            Long dataSourceId, Long appId, String dataSourceCode, MetadataScope scope, Long tenantId,
            Long currentPublishedVersionId, boolean enabled, Instant createdAt, Instant updatedAt
    ) {
        this(dataSourceId, appId, dataSourceCode, scope, tenantId, currentPublishedVersionId, enabled,
                createdAt, updatedAt, 0L);
    }

    public ExchangeDataSource {
        requirePositive(dataSourceId, "dataSourceId");
        validateCode(dataSourceCode, "dataSourceCode");
        new io.saasforge.metadata.MetadataOwner(scope, appId, tenantId)
                .requireSupported(java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT));
        requireOptionalPositive(currentPublishedVersionId, "currentPublishedVersionId");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (updatedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("updatedAt cannot precede createdAt");
        }
        if (stateVersion < 0) {
            throw new IllegalArgumentException("stateVersion cannot be negative");
        }
    }

    public static ExchangeDataSource create(
            Long dataSourceId,
            Long appId,
            String dataSourceCode,
            MetadataScope scope,
            Long tenantId,
            Instant createdAt
    ) {
        return new ExchangeDataSource(
                dataSourceId,
                appId,
                dataSourceCode,
                scope,
                tenantId,
                null,
                true,
                createdAt,
                createdAt,
                0L
        );
    }

    public ExchangeDataSource publish(Long versionId, Instant updatedAt) {
        requirePositive(versionId, "versionId");
        requireUpdateTime(updatedAt);
        return new ExchangeDataSource(
                dataSourceId,
                appId,
                dataSourceCode,
                scope,
                tenantId,
                versionId,
                enabled,
                createdAt,
                updatedAt,
                stateVersion + 1
        );
    }

    public ExchangeDataSource enable(Instant updatedAt) {
        return withEnabled(true, updatedAt);
    }

    public ExchangeDataSource disable(Instant updatedAt) {
        return withEnabled(false, updatedAt);
    }

    private ExchangeDataSource withEnabled(boolean enabled, Instant updatedAt) {
        requireUpdateTime(updatedAt);
        return new ExchangeDataSource(
                dataSourceId,
                appId,
                dataSourceCode,
                scope,
                tenantId,
                currentPublishedVersionId,
                enabled,
                createdAt,
                updatedAt,
                stateVersion + 1
        );
    }

    private void requireUpdateTime(Instant updatedAt) {
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (updatedAt.isBefore(this.updatedAt)) {
            throw new IllegalArgumentException("updatedAt cannot move backwards");
        }
    }

    public io.saasforge.metadata.MetadataOwner owner() {
        return new io.saasforge.metadata.MetadataOwner(scope, appId, tenantId);
    }

    private static void validateCode(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must be non-blank and trimmed");
        }
    }

    private static void requirePositive(Long value, String name) {
        Objects.requireNonNull(value, name);
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void requireOptionalPositive(Long value, String name) {
        if (value != null && value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
