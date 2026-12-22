package io.saasforge.dataexchange.domain.template;

import io.saasforge.metadata.MetadataScope;

import java.time.Instant;
import java.util.Objects;

public record ExchangeTemplate(
        Long templateId,
        Long appId,
        String templateCode,
        ExchangeDirection direction,
        MetadataScope scope,
        Long tenantId,
        Long currentPublishedVersionId,
        boolean enabled,
        Instant createdAt,
        Instant updatedAt
) {

    public ExchangeTemplate {
        requirePositive(templateId, "templateId");
        validateCode(templateCode, "templateCode");
        Objects.requireNonNull(direction, "direction");
        new io.saasforge.metadata.MetadataOwner(scope, appId, tenantId)
                .requireSupported(java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT));
        requireOptionalPositive(currentPublishedVersionId, "currentPublishedVersionId");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (updatedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("updatedAt cannot precede createdAt");
        }
    }

    public static ExchangeTemplate create(
            Long templateId,
            Long appId,
            String templateCode,
            ExchangeDirection direction,
            MetadataScope scope,
            Long tenantId,
            Instant createdAt
    ) {
        return new ExchangeTemplate(
                templateId,
                appId,
                templateCode,
                direction,
                scope,
                tenantId,
                null,
                true,
                createdAt,
                createdAt
        );
    }

    public ExchangeTemplate publish(Long versionId, Instant updatedAt) {
        requirePositive(versionId, "versionId");
        requireUpdateTime(updatedAt);
        return new ExchangeTemplate(
                templateId,
                appId,
                templateCode,
                direction,
                scope,
                tenantId,
                versionId,
                enabled,
                createdAt,
                updatedAt
        );
    }

    public ExchangeTemplate enable(Instant updatedAt) {
        return withEnabled(true, updatedAt);
    }

    public ExchangeTemplate disable(Instant updatedAt) {
        return withEnabled(false, updatedAt);
    }

    private ExchangeTemplate withEnabled(boolean enabled, Instant updatedAt) {
        requireUpdateTime(updatedAt);
        return new ExchangeTemplate(
                templateId,
                appId,
                templateCode,
                direction,
                scope,
                tenantId,
                currentPublishedVersionId,
                enabled,
                createdAt,
                updatedAt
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
