package io.saasforge.scheduledtask.core.model;

import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** Trusted maintainer of a mutable definition. SYSTEM executions have a reference, never a fake user ID. */
public record ScheduledTaskDefinitionActor(PrincipalType type, Long id, String reference) {

    public ScheduledTaskDefinitionActor {
        Objects.requireNonNull(type, "type must not be null");
        if (type == PrincipalType.SYS_USER) {
            if (id == null || id <= 0) {
                throw new IllegalArgumentException("SYS_USER requires a positive id");
            }
        } else if (type != PrincipalType.SYSTEM || id != null || reference == null || reference.isBlank()) {
            throw new IllegalArgumentException("SYSTEM requires an execution reference and no actor id");
        }
    }

    public static ScheduledTaskDefinitionActor system(String reference) {
        return new ScheduledTaskDefinitionActor(PrincipalType.SYSTEM, null, reference);
    }

    public static ScheduledTaskDefinitionActor from(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.actor().actorType() != PrincipalType.SYS_USER) {
            throw new IllegalArgumentException("definition maintenance requires SYS_USER");
        }
        return new ScheduledTaskDefinitionActor(PrincipalType.SYS_USER, context.actor().actorId(), context.traceId());
    }
}
