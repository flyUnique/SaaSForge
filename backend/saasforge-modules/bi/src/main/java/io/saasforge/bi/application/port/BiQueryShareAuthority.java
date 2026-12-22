package io.saasforge.bi.application.port;

import io.saasforge.bi.domain.version.BiContractSupport;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityDataScope;

import java.util.List;
import java.util.Set;

public record BiQueryShareAuthority(
        Long queryVersionId,
        String queryDigest,
        String securityContractDigest,
        String issuerScopeFingerprint,
        List<SecurityDataScope> dataScopes,
        Set<String> permissionCodes,
        Set<Long> orgIds,
        Set<Long> positionIds
) {
    public BiQueryShareAuthority {
        BiContractSupport.requirePositive(queryVersionId, "queryVersionId");
        BiContractSupport.requireDigest(queryDigest, "queryDigest");
        BiContractSupport.requireDigest(securityContractDigest, "securityContractDigest");
        BiContractSupport.requireDigest(issuerScopeFingerprint, "issuerScopeFingerprint");
        dataScopes = List.copyOf(dataScopes);
        permissionCodes = Set.copyOf(permissionCodes);
        orgIds = Set.copyOf(orgIds);
        positionIds = Set.copyOf(positionIds);
        if (dataScopes.isEmpty() || dataScopes.stream().anyMatch(scope -> scope.bindingId() != null
                || scope.scopeType() != DataScopeType.ALL && scope.scopeType() != DataScopeType.DEPARTMENT)) {
            throw new IllegalArgumentException("BI_SHARE_SCOPE_UNSUPPORTED");
        }
    }
}
