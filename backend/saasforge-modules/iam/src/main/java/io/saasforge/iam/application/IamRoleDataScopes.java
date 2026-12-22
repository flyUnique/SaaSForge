package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamDataScope;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

final class IamRoleDataScopes {
    private IamRoleDataScopes() {
    }

    static Optional<String> conflictingResource(Collection<IamDataScope> scopes) {
        Map<String, Long> byResource = new HashMap<>();
        for (IamDataScope scope : scopes) {
            Long existing = byResource.putIfAbsent(scope.resourceCode(), scope.dataScopeId());
            if (existing != null && !existing.equals(scope.dataScopeId())) {
                return Optional.of(scope.resourceCode());
            }
        }
        return Optional.empty();
    }
}
