package io.saasforge.security;

import java.util.Objects;

/** Trusted action identity, including executions that have no registered principal. */
public record SecurityActor(PrincipalType actorType, Long actorId, String displayName, String userType) {
    public SecurityActor {
        Objects.requireNonNull(actorType, "actorType must not be null");
        if (actorType == PrincipalType.ANONYMOUS) {
            if (actorId != null) {
                throw new IllegalArgumentException("anonymous actor id must be empty");
            }
        } else if (actorType == PrincipalType.SYSTEM && actorId == null) {
            // The SecurityContext supplies the execution reference.
        } else if (actorId == null || actorId <= 0) {
            throw new IllegalArgumentException("registered actor id must be positive");
        }
        if (actorType == PrincipalType.SYS_USER && (userType == null || userType.isBlank())) {
            throw new IllegalArgumentException("sys user actor requires userType");
        }
        if (actorType != PrincipalType.SYS_USER && userType != null) {
            throw new IllegalArgumentException("userType is only valid for SYS_USER");
        }
    }

    public static SecurityActor authenticated(SecurityPrincipal principal) {
        Objects.requireNonNull(principal, "principal must not be null");
        return new SecurityActor(principal.principalType(), principal.principalId(), principal.displayName(), principal.userType());
    }

    public static SecurityActor system() {
        return new SecurityActor(PrincipalType.SYSTEM, null, "System", null);
    }

    public static SecurityActor anonymous() {
        return new SecurityActor(PrincipalType.ANONYMOUS, null, "Anonymous", null);
    }
}
