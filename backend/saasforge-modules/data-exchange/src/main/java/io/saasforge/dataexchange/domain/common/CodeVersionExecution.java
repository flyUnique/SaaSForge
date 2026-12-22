package io.saasforge.dataexchange.domain.common;

import io.saasforge.security.PrincipalType;

import java.util.Objects;

/** The actual CODE executor. Unregistered system execution has no principal ID. */
public record CodeVersionExecution(PrincipalType actorType, Long actorId, String executionRef) {
    public CodeVersionExecution {
        Objects.requireNonNull(actorType, "actorType");
        if (actorType == PrincipalType.SYSTEM) {
            if (actorId != null) throw new IllegalArgumentException("SYSTEM CODE execution has no actor ID");
        } else if (actorType != PrincipalType.SYS_USER || actorId == null || actorId <= 0) {
            throw new IllegalArgumentException("CODE execution requires SYSTEM or a registered SYS_USER");
        }
        Objects.requireNonNull(executionRef, "executionRef");
        if (executionRef.isBlank() || !executionRef.equals(executionRef.trim()) || executionRef.length() > 512
                || executionRef.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("CODE execution requires an explicit bounded execution reference");
        }
    }

    public static CodeVersionExecution system(String executionRef) {
        return new CodeVersionExecution(PrincipalType.SYSTEM, null, executionRef);
    }

    public static CodeVersionExecution administrative(Long actorId, String executionRef) {
        return new CodeVersionExecution(PrincipalType.SYS_USER, actorId, executionRef);
    }
}
