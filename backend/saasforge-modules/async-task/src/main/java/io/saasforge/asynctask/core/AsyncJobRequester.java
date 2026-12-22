package io.saasforge.asynctask.core;

import io.saasforge.security.PrincipalType;

import java.util.Objects;

public record AsyncJobRequester(PrincipalType actorType, Long actorId) {

    public AsyncJobRequester {
        Objects.requireNonNull(actorType, "actorType must not be null");
        if (actorType == PrincipalType.ANONYMOUS) {
            if (actorId != null) {
                throw new IllegalArgumentException("anonymous requester id must be empty");
            }
        } else if (actorType != PrincipalType.SYSTEM || actorId != null) {
            if (actorId == null || actorId <= 0) {
                throw new IllegalArgumentException("registered requester id must be positive");
            }
        }
    }

    public static AsyncJobRequester fromSecurityContext(io.saasforge.security.SecurityContext context) {
        var actor=Objects.requireNonNull(context,"trusted context required").actor();
        return new AsyncJobRequester(actor.actorType(),actor.actorId());
    }

    public static AsyncJobRequester system() {
        return new AsyncJobRequester(PrincipalType.SYSTEM, null);
    }
}
