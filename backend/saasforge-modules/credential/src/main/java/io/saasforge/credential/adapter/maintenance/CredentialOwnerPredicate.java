package io.saasforge.credential.adapter.maintenance;

import io.saasforge.credential.core.model.CredentialScope;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

record CredentialOwnerPredicate(String sql, List<Long> ids) {
    static final String SAME_OWNER =
            "r.owner_scope=s.owner_scope AND r.app_id IS NOT DISTINCT FROM s.app_id "
                    + "AND r.tenant_id IS NOT DISTINCT FROM s.tenant_id";

    static CredentialOwnerPredicate forAlias(CredentialScope scope, String alias) {
        String prefix = alias + ".";
        return switch (scope.ownerScope()) {
            case TENANT -> new CredentialOwnerPredicate(prefix + "owner_scope='TENANT' AND "
                    + prefix + "app_id=? AND " + prefix + "tenant_id=?", List.of(scope.appId(), scope.tenantId()));
            case APP -> new CredentialOwnerPredicate(prefix + "owner_scope='APP' AND "
                    + prefix + "app_id=? AND " + prefix + "tenant_id IS NULL", List.of(scope.appId()));
            case GLOBAL -> new CredentialOwnerPredicate(prefix + "owner_scope='GLOBAL' AND "
                    + prefix + "app_id IS NULL AND " + prefix + "tenant_id IS NULL", List.of());
        };
    }

    Object[] arguments(List<?> beforeOwner, Object... afterOwner) {
        var values = new ArrayList<Object>(beforeOwner);
        values.addAll(ids);
        Collections.addAll(values, afterOwner);
        return values.toArray();
    }
}
