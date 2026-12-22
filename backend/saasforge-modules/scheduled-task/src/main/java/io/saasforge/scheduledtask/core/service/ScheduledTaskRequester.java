package io.saasforge.scheduledtask.core.service;

import io.saasforge.security.PrincipalType;

import java.util.Objects;

public record ScheduledTaskRequester(PrincipalType actorType, Long actorId) {

    public ScheduledTaskRequester {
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

    public static ScheduledTaskRequester system() {
        return new ScheduledTaskRequester(PrincipalType.SYSTEM, null);
    }
}
