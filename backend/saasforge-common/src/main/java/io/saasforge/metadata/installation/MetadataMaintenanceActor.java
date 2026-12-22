package io.saasforge.metadata.installation;

import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** Current configuration maintainer, independent from resource ownership and publication actions. */
public record MetadataMaintenanceActor(PrincipalType type, Long id, String executionReference) {
    public MetadataMaintenanceActor {
        Objects.requireNonNull(type, "type");
        if (type == PrincipalType.SYS_USER) {
            if (id == null || id <= 0 || executionReference != null) {
                throw new IllegalArgumentException("Registered metadata maintenance requires a positive user ID and no system execution source");
            }
        } else if (type == PrincipalType.SYSTEM) {
            if (id != null || executionReference == null || executionReference.isBlank()
                    || executionReference.length() > 200 || !executionReference.equals(executionReference.trim())
                    || executionReference.chars().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Unregistered metadata maintenance requires an explicit execution source and no actor ID");
            }
        } else {
            throw new IllegalArgumentException("Metadata maintenance requires SYS_USER or unregistered SYSTEM");
        }
    }

    public static MetadataMaintenanceActor from(SecurityContext context) {
        Objects.requireNonNull(context, "context");
        if (context.actor().actorType() != PrincipalType.SYS_USER) {
            throw new IllegalArgumentException("Metadata authoring requires a trusted SYS_USER");
        }
        return new MetadataMaintenanceActor(PrincipalType.SYS_USER, context.actor().actorId(), null);
    }

    public static MetadataMaintenanceActor fromSystemExecution(SecurityContext context) {
        Objects.requireNonNull(context, "context");
        if (context.authMethod() != AuthenticationMethod.SYSTEM_EXECUTION
                || context.actor().actorType() != PrincipalType.SYSTEM || context.actor().actorId() != null) {
            throw new IllegalArgumentException("Metadata system maintenance requires a trusted execution context");
        }
        return system(context.executionReference());
    }

    public static MetadataMaintenanceActor system(String executionReference) {
        return new MetadataMaintenanceActor(PrincipalType.SYSTEM, null, executionReference);
    }
}
