package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamDataScopeGrant;
import io.saasforge.security.SecurityDataScope;

import java.util.List;

final class IamSecurityDataScopes {
    private IamSecurityDataScopes() {
    }

    static List<SecurityDataScope> from(List<IamDataScopeGrant> grants) {
        return grants.stream()
                .map(grant -> new SecurityDataScope(grant.resourceCode(), grant.scopeType(), grant.bindingId()))
                .toList();
    }
}
