package io.saasforge.dataexchange.domain.query;

import io.saasforge.metadata.MetadataScope;

import java.time.Instant;
import java.util.Objects;

public record ExchangeQuery(
        Long queryId,
        Long appId,
        String queryCode,
        MetadataScope scope,
        Long tenantId,
        Long currentPublishedVersionId,
        boolean enabled,
        Instant createdAt,
        Instant updatedAt,
        long stateVersion
) {

    public ExchangeQuery(
            Long queryId, Long appId, String queryCode, MetadataScope scope, Long tenantId,
            Long currentPublishedVersionId, boolean enabled, Instant createdAt, Instant updatedAt
    ) {
        this(queryId, appId, queryCode, scope, tenantId, currentPublishedVersionId, enabled,
                createdAt, updatedAt, 0L);
    }

    public ExchangeQuery {
        requirePositive(queryId, "queryId");
        validateCode(queryCode, "queryCode");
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

    public static ExchangeQuery create(
            Long queryId,
            Long appId,
            String queryCode,
            MetadataScope scope,
            Long tenantId,
            Instant createdAt
    ) {
        return new ExchangeQuery(
                queryId,
                appId,
                queryCode,
                scope,
                tenantId,
                null,
                true,
                createdAt,
                createdAt,
                0L
        );
    }

    public ExchangeQuery publish(Long versionId, Instant updatedAt) {
        requirePositive(versionId, "versionId");
        requireUpdateTime(updatedAt);
        return new ExchangeQuery(
                queryId,
                appId,
                queryCode,
                scope,
                tenantId,
                versionId,
                enabled,
                createdAt,
                updatedAt,
                stateVersion + 1
        );
    }

    public ExchangeQuery enable(Instant updatedAt) {
        return withEnabled(true, updatedAt);
    }

    public ExchangeQuery disable(Instant updatedAt) {
        return withEnabled(false, updatedAt);
    }

    private ExchangeQuery withEnabled(boolean enabled, Instant updatedAt) {
        requireUpdateTime(updatedAt);
        return new ExchangeQuery(
                queryId,
                appId,
                queryCode,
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
