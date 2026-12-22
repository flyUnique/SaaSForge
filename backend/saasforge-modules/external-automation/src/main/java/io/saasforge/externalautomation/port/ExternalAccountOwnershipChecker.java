package io.saasforge.externalautomation.port;

import io.saasforge.externalautomation.core.ExternalAccountOwner;
import io.saasforge.externalautomation.application.ExternalAutomationAccessDeniedException;
import io.saasforge.security.SecurityContext;
import java.util.Objects;

/** Validates business ownership from trusted context; implementations may support delegated owners. */
@FunctionalInterface
public interface ExternalAccountOwnershipChecker {
    void requireAccess(SecurityContext context, ExternalAccountOwner owner);

    static ExternalAccountOwnershipChecker matchingActor() {
        return (context, owner) -> {
            Objects.requireNonNull(context, "context must not be null");
            Objects.requireNonNull(owner, "owner must not be null");
            if (!owner.ownerType().equals(context.actor().actorType().name())
                    || !owner.ownerId().equals(context.actor().actorId())) {
                throw new ExternalAutomationAccessDeniedException("external account owner is not authorized");
            }
        };
    }
}
