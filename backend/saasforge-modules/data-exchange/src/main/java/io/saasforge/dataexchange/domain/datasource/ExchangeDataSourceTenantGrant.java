package io.saasforge.dataexchange.domain.datasource;

import java.time.Instant;
import java.util.Objects;

public record ExchangeDataSourceTenantGrant(
        Long grantId,
        Long dataSourceId,
        Long tenantId,
        Long grantedBy,
        Instant createdAt,
        long grantVersion
) {

    public ExchangeDataSourceTenantGrant(
            Long grantId, Long dataSourceId, Long tenantId, Long grantedBy, Instant createdAt
    ) {
        this(grantId, dataSourceId, tenantId, grantedBy, createdAt, 0L);
    }

    public ExchangeDataSourceTenantGrant {
        requirePositive(grantId, "grantId");
        requirePositive(dataSourceId, "dataSourceId");
        requirePositive(tenantId, "tenantId");
        requirePositive(grantedBy, "grantedBy");
        Objects.requireNonNull(createdAt, "createdAt");
        if (grantVersion < 0) {
            throw new IllegalArgumentException("grantVersion cannot be negative");
        }
    }

    public static ExchangeDataSourceTenantGrant create(
            Long grantId,
            Long dataSourceId,
            Long tenantId,
            Long grantedBy,
            Instant createdAt
    ) {
        return new ExchangeDataSourceTenantGrant(
                grantId,
                dataSourceId,
                tenantId,
                grantedBy,
                createdAt,
                0L
        );
    }

    private static void requirePositive(Long value, String name) {
        Objects.requireNonNull(value, name);
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
