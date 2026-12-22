package io.saasforge.dataexchange.application.query;

import io.saasforge.dataexchange.domain.common.ExchangeArchiveReason;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;

import java.util.Objects;

public record PublishedQueryExecutionStamp(
        Long appId,
        Long tenantId,
        Long queryId,
        Long queryVersionId,
        String queryVersionDigest,
        long queryStateVersion,
        ExchangeVersionStatus queryVersionStatus,
        ExchangeArchiveReason queryArchiveReason,
        boolean queryPinnedExecutionAllowed,
        Long dataSourceId,
        Long dataSourceVersionId,
        String dataSourceVersionDigest,
        long dataSourceStateVersion,
        ExchangeVersionStatus dataSourceVersionStatus,
        ExchangeArchiveReason dataSourceArchiveReason,
        boolean dataSourcePinnedExecutionAllowed,
        MetadataScope queryScope,
        Long queryOwnerTenantId,
        MetadataScope dataSourceScope,
        Long dataSourceOwnerTenantId,
        Long grantId,
        Long grantVersion,
        String securityScopeContractDigest,
        String canonicalScopeFingerprint,
        Long configRevisionId,
        String bindingDigest,
        String digest
) {

    public PublishedQueryExecutionStamp {
        requirePositive(appId, "appId");
        requirePositive(tenantId, "tenantId");
        requirePositive(queryId, "queryId");
        requirePositive(queryVersionId, "queryVersionId");
        requireDigest(queryVersionDigest, "queryVersionDigest");
        requireNonNegative(queryStateVersion, "queryStateVersion");
        Objects.requireNonNull(queryVersionStatus, "queryVersionStatus");
        validateExecutionPolicy(
                "query",
                queryVersionStatus,
                queryArchiveReason,
                queryPinnedExecutionAllowed
        );
        requirePositive(dataSourceId, "dataSourceId");
        requirePositive(dataSourceVersionId, "dataSourceVersionId");
        requireDigest(dataSourceVersionDigest, "dataSourceVersionDigest");
        requireNonNegative(dataSourceStateVersion, "dataSourceStateVersion");
        Objects.requireNonNull(dataSourceVersionStatus, "dataSourceVersionStatus");
        validateExecutionPolicy(
                "dataSource",
                dataSourceVersionStatus,
                dataSourceArchiveReason,
                dataSourcePinnedExecutionAllowed
        );
        requireOwner(appId, queryScope, queryOwnerTenantId, tenantId, "query");
        requireOwner(appId, dataSourceScope, dataSourceOwnerTenantId, tenantId, "dataSource");
        if (queryScope == MetadataScope.APP && dataSourceScope != MetadataScope.APP) {
            throw new IllegalArgumentException("App shared query cannot use a tenant private data source");
        }
        if (dataSourceScope == MetadataScope.APP) {
            requirePositive(grantId, "grantId");
            Objects.requireNonNull(grantVersion, "grantVersion");
            requireNonNegative(grantVersion, "grantVersion");
        } else if (grantId != null || grantVersion != null) {
            throw new IllegalArgumentException("tenant owned data source must not have grant facts");
        }
        requireDigest(securityScopeContractDigest, "securityScopeContractDigest");
        requireDigest(canonicalScopeFingerprint, "canonicalScopeFingerprint");
        if (configRevisionId != null) {
            requirePositive(configRevisionId, "configRevisionId");
            requireDigest(bindingDigest, "bindingDigest");
        } else if (bindingDigest != null) {
            throw new IllegalArgumentException("binding digest requires configuration revision");
        }
        requireDigest(digest, "digest");
        if (!digest.equals(boundDigest(configRevisionId, bindingDigest, calculateDigest(
                appId, tenantId, queryId, queryVersionId, queryVersionDigest, queryStateVersion,
                queryVersionStatus, queryArchiveReason, queryPinnedExecutionAllowed,
                dataSourceId, dataSourceVersionId, dataSourceVersionDigest, dataSourceStateVersion,
                dataSourceVersionStatus, dataSourceArchiveReason, dataSourcePinnedExecutionAllowed,
                queryScope, queryOwnerTenantId, dataSourceScope, dataSourceOwnerTenantId,
                grantId, grantVersion, securityScopeContractDigest, canonicalScopeFingerprint
        )))) {
            throw new IllegalArgumentException("digest does not match published query execution stamp");
        }
    }

    public static PublishedQueryExecutionStamp create(
            Long appId,
            Long tenantId,
            Long queryId,
            Long queryVersionId,
            String queryVersionDigest,
            long queryStateVersion,
            ExchangeVersionStatus queryVersionStatus,
            ExchangeArchiveReason queryArchiveReason,
            boolean queryPinnedExecutionAllowed,
            Long dataSourceId,
            Long dataSourceVersionId,
            String dataSourceVersionDigest,
            long dataSourceStateVersion,
            ExchangeVersionStatus dataSourceVersionStatus,
            ExchangeArchiveReason dataSourceArchiveReason,
            boolean dataSourcePinnedExecutionAllowed,
            MetadataScope queryScope,
            Long queryOwnerTenantId,
            MetadataScope dataSourceScope,
            Long dataSourceOwnerTenantId,
            Long grantId,
            Long grantVersion,
            String securityScopeContractDigest,
            String canonicalScopeFingerprint
    ) {
        return create(appId, tenantId, queryId, queryVersionId, queryVersionDigest, queryStateVersion,
                queryVersionStatus, queryArchiveReason, queryPinnedExecutionAllowed, dataSourceId,
                dataSourceVersionId, dataSourceVersionDigest, dataSourceStateVersion, dataSourceVersionStatus,
                dataSourceArchiveReason, dataSourcePinnedExecutionAllowed, queryScope, queryOwnerTenantId, dataSourceScope, dataSourceOwnerTenantId, grantId, grantVersion,
                securityScopeContractDigest, canonicalScopeFingerprint, null, null);
    }

    public static PublishedQueryExecutionStamp create(
            Long appId,
            Long tenantId,
            Long queryId,
            Long queryVersionId,
            String queryVersionDigest,
            long queryStateVersion,
            ExchangeVersionStatus queryVersionStatus,
            ExchangeArchiveReason queryArchiveReason,
            boolean queryPinnedExecutionAllowed,
            Long dataSourceId,
            Long dataSourceVersionId,
            String dataSourceVersionDigest,
            long dataSourceStateVersion,
            ExchangeVersionStatus dataSourceVersionStatus,
            ExchangeArchiveReason dataSourceArchiveReason,
            boolean dataSourcePinnedExecutionAllowed,
            MetadataScope queryScope,
            Long queryOwnerTenantId,
            MetadataScope dataSourceScope,
            Long dataSourceOwnerTenantId,
            Long grantId,
            Long grantVersion,
            String securityScopeContractDigest,
            String canonicalScopeFingerprint,
            Long configRevisionId, String bindingDigest
    ) {
        String digest = boundDigest(configRevisionId, bindingDigest, calculateDigest(appId, tenantId, queryId,
                queryVersionId, queryVersionDigest, queryStateVersion, queryVersionStatus, queryArchiveReason,
                queryPinnedExecutionAllowed, dataSourceId, dataSourceVersionId, dataSourceVersionDigest,
                dataSourceStateVersion, dataSourceVersionStatus, dataSourceArchiveReason,
                dataSourcePinnedExecutionAllowed, queryScope, queryOwnerTenantId, dataSourceScope, dataSourceOwnerTenantId, grantId, grantVersion, securityScopeContractDigest,
                canonicalScopeFingerprint));
        return new PublishedQueryExecutionStamp(appId, tenantId, queryId, queryVersionId, queryVersionDigest,
                queryStateVersion, queryVersionStatus, queryArchiveReason, queryPinnedExecutionAllowed,
                dataSourceId, dataSourceVersionId, dataSourceVersionDigest, dataSourceStateVersion,
                dataSourceVersionStatus, dataSourceArchiveReason, dataSourcePinnedExecutionAllowed, queryScope, queryOwnerTenantId, dataSourceScope, dataSourceOwnerTenantId, grantId,
                grantVersion, securityScopeContractDigest, canonicalScopeFingerprint, configRevisionId,
                bindingDigest, digest);
    }

    private static String boundDigest(Long revisionId, String bindingDigest, String unboundDigest) {
        return revisionId == null ? unboundDigest
                : ExchangeContentDigest.sha256("QUERY_CONFIGURATION_V1", unboundDigest, revisionId, bindingDigest);
    }

    private static String calculateDigest(Object... values) {
        return ExchangeContentDigest.sha256(values);
    }

    private static void requireOwner(Long appId, MetadataScope scope, Long ownerTenantId, Long tenantId, String resource) {
        new io.saasforge.metadata.MetadataOwner(scope, appId, ownerTenantId)
                .requireSupported(java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT));
        if ((scope == MetadataScope.APP && ownerTenantId != null)
                || (scope == MetadataScope.TENANT && !tenantId.equals(ownerTenantId))) {
            throw new IllegalArgumentException(resource + " ownership does not match execution scope");
        }
    }

    private static void requirePositive(Long value, String name) {
        Objects.requireNonNull(value, name);
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void requireNonNegative(long value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must not be negative");
        }
    }

    private static void requireDigest(String value, String name) {
        ExchangeContentDigest.requireLowercaseSha256(value, name);
    }

    private static void validateExecutionPolicy(
            String resource,
            ExchangeVersionStatus status,
            ExchangeArchiveReason archiveReason,
            boolean pinnedExecutionAllowed
    ) {
        boolean published = status == ExchangeVersionStatus.PUBLISHED
                && archiveReason == null
                && pinnedExecutionAllowed;
        boolean archived = status == ExchangeVersionStatus.ARCHIVED
                && archiveReason != null
                && pinnedExecutionAllowed == archiveReason.pinnedExecutionAllowed();
        boolean sealedQuery = "query".equals(resource)
                && status == ExchangeVersionStatus.SEALED
                && archiveReason == null
                && pinnedExecutionAllowed;
        if (!published && !archived && !sealedQuery) {
            throw new IllegalArgumentException(resource + " execution policy is invalid");
        }
    }

    @Override
    public String toString() {
        return "PublishedQueryExecutionStamp[appId=" + appId
                + ", tenantId=" + tenantId
                + ", queryId=" + queryId
                + ", queryVersionId=" + queryVersionId
                + ", queryStateVersion=" + queryStateVersion
                + ", dataSourceId=" + dataSourceId
                + ", dataSourceVersionId=" + dataSourceVersionId
                + ", dataSourceStateVersion=" + dataSourceStateVersion
                + ", queryScope=" + queryScope
                + ", queryOwnerTenantId=" + queryOwnerTenantId
                + ", dataSourceScope=" + dataSourceScope
                + ", dataSourceOwnerTenantId=" + dataSourceOwnerTenantId
                + ", grantId=" + grantId
                + ", grantVersion=" + grantVersion
                + ", digest=" + digest
                + "]";
    }
}
