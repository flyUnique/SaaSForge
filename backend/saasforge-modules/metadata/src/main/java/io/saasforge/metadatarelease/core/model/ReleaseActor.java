package io.saasforge.metadatarelease.core.model;

import io.saasforge.security.PrincipalType;

import java.util.Objects;

public record ReleaseActor(
        PrincipalType type,
        Long id,
        String executionReference
) {
    public ReleaseActor {
        Objects.requireNonNull(type, "type must not be null");
        if (type != PrincipalType.SYS_USER && type != PrincipalType.SYSTEM) {
            throw new IllegalArgumentException("Metadata release actor must be SYS_USER or SYSTEM");
        }
        if (type == PrincipalType.SYSTEM) {
            if (id != null) {
                throw new IllegalArgumentException("SYSTEM actor id must be null");
            }
            if (executionReference == null) throw new IllegalArgumentException("executionReference must not be blank");
        } else {
            id = ReleaseModelRules.positive(id, "id");
        }
        if (executionReference != null && (executionReference.isBlank() || executionReference.length() > 256
                || !executionReference.equals(executionReference.trim()) || executionReference.chars().anyMatch(Character::isISOControl)))
            throw new IllegalArgumentException("executionReference is not a valid execution reference");
    }
}
