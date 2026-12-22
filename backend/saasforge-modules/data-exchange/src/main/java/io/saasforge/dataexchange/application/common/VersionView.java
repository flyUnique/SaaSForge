package io.saasforge.dataexchange.application.common;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;

public record VersionView(
        ExchangeResourceType resourceType,
        Long resourceId,
        Long versionId,
        int versionNo,
        ExchangeConfigSource source,
        ExchangeVersionStatus status,
        String contentDigest,
        boolean credentialsConfigured
) {
    public VersionView(ExchangeResourceType resourceType, Long resourceId, Long versionId, int versionNo,
            ExchangeConfigSource source, ExchangeVersionStatus status, String contentDigest) {
        this(resourceType, resourceId, versionId, versionNo, source, status, contentDigest, false);
    }
}
