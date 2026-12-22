package io.saasforge.dataexchange.application.release;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.metadata.installation.NativeMetadataOwner;

import java.util.Objects;

/** Exact existing native content and effective targets, independent from an installation candidate's identity. */
public record ExchangePublishedSelection(NativeMetadataOwner owner, ExchangeResourceType type,
        @JsonSerialize(using = ToStringSerializer.class) Long resourceId,
        @JsonSerialize(using = ToStringSerializer.class) Long versionId, String contentDigest, String nativeStateDigest,
        ExchangeCandidateBindings.DataSourceTarget dataSource, ExchangeCandidateBindings.QueryTarget query,
        ExchangeCandidateBindings.Workbook workbook, ExchangeCandidateBindings.Handler handler) {
    public ExchangePublishedSelection {
        Objects.requireNonNull(owner); Objects.requireNonNull(type);
        ExchangeCandidateRef.positive(resourceId, "resourceId"); ExchangeCandidateRef.positive(versionId, "versionId");
        ExchangeContentDigest.requireLowercaseSha256(contentDigest, "contentDigest");
        ExchangeContentDigest.requireLowercaseSha256(nativeStateDigest, "nativeStateDigest");
        if (type == ExchangeResourceType.DATA_SOURCE && (dataSource == null || !owner.equals(dataSource.owner())
                || !resourceId.equals(dataSource.resourceId()) || !versionId.equals(dataSource.versionId())
                || !contentDigest.equals(dataSource.contentDigest()) || query != null || workbook != null || handler != null)
                || type == ExchangeResourceType.QUERY && (dataSource == null || query != null || workbook != null || handler != null)
                || type == ExchangeResourceType.TEMPLATE && dataSource != null
                || dataSource != null && dataSource.candidate() != null || query != null && query.candidate() != null)
            throw new IllegalArgumentException("EXCHANGE_PUBLISHED_SELECTION_INVALID");
        if (dataSource != null) requireOwner(owner, dataSource.owner());
        if (query != null) requireOwner(owner, query.owner());
    }

    private static void requireOwner(NativeMetadataOwner root, NativeMetadataOwner dependency) {
        if (!root.appId().equals(dependency.appId()) || dependency.tenantId() != null && !dependency.tenantId().equals(root.tenantId()))
            throw new IllegalArgumentException("EXCHANGE_PUBLISHED_SELECTION_OWNER_INVALID");
    }
}
