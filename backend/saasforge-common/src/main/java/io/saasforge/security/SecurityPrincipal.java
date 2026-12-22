package io.saasforge.security;

import java.util.Objects;

public record SecurityPrincipal(
        PrincipalType principalType,
        Long principalId,
        String displayName,
        String userType
) {
    public SecurityPrincipal {
        Objects.requireNonNull(principalType, "principalType must not be null");
        if (principalType == PrincipalType.ANONYMOUS || principalId == null || principalId <= 0) {
            throw new IllegalArgumentException("authenticated principal requires a registered positive id");
        }
        if (principalType == PrincipalType.SYS_USER && (userType == null || userType.isBlank())) {
            throw new IllegalArgumentException("sys user principal requires userType");
        }
        if (principalType != PrincipalType.SYS_USER && userType != null) {
            throw new IllegalArgumentException("userType is only valid for SYS_USER");
        }
    }
}
