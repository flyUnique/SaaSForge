package io.saasforge.dataexchange.application.query;

import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

final class ExchangeQueryPermissionSupport {

    private ExchangeQueryPermissionSupport() {
    }

    static void requireExplicitPermission(SecurityContext context, String permissionCode) {
        Objects.requireNonNull(context, "context");
        if (context.actor().actorType() != PrincipalType.SYS_USER
                || !context.hasExplicitPermission(permissionCode)) {
            throw ExchangeConfigurationException.forbidden(permissionCode);
        }
    }

}
