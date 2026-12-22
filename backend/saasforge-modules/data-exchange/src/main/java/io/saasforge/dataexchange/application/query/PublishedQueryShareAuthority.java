package io.saasforge.dataexchange.application.query;

import io.saasforge.dataexchange.application.security.CanonicalDataScopeSet;

/** A server-derived delegation ceiling; the issuer is not the public execution principal. */
public record PublishedQueryShareAuthority(
        Long queryVersionId,
        String queryDigest,
        String securityContractDigest,
        CanonicalDataScopeSet scopes,
        String requiredPermissionCode
) {
}
