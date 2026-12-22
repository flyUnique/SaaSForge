package io.saasforge.fileparsing.port;

import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** Publication authority resolved by the application or registered code provider. */
public record FileParseProfilePublication(
        Long appId,
        PrincipalType actorType,
        Long actorId,
        String executionReference
) {
    public FileParseProfilePublication {
        if (appId == null || appId <= 0) {
            throw new IllegalArgumentException("appId must be positive");
        }
        Objects.requireNonNull(actorType, "actorType must not be null");
        if (actorType == PrincipalType.SYS_USER) {
            if (actorId == null || actorId <= 0 || executionReference != null) {
                throw new IllegalArgumentException("user publication requires a registered actor");
            }
        } else if (actorType == PrincipalType.SYSTEM) {
            if (actorId != null || executionReference == null || executionReference.isBlank()) {
                throw new IllegalArgumentException("system publication requires an execution reference");
            }
        } else {
            throw new IllegalArgumentException("profile publication only permits SYS_USER or SYSTEM");
        }
    }

    public static FileParseProfilePublication user(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.actor().actorType() != PrincipalType.SYS_USER) {
            throw new IllegalArgumentException("user publication requires a SYS_USER context");
        }
        return new FileParseProfilePublication(context.appId(), context.actor().actorType(),
                context.actor().actorId(), null);
    }

    public static FileParseProfilePublication system(Long appId, String executionReference) {
        return new FileParseProfilePublication(appId, PrincipalType.SYSTEM, null, executionReference);
    }
}
