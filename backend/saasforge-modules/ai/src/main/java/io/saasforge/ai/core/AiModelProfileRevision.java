package io.saasforge.ai.core;

import java.time.Instant;
import java.util.Objects;

/** Immutable configuration action, containing the complete resulting model profile. */
public record AiModelProfileRevision(Long id, AiManagedModelProfile profile, Action action, Long actorId, Instant occurredAt) {
    public enum Action { CREATE, UPDATE, ENABLE, DISABLE }
    public AiModelProfileRevision {
        AiManagedModelProfile.requireId(id, "id");
        Objects.requireNonNull(profile, "profile must not be null");
        Objects.requireNonNull(action, "action must not be null");
        AiManagedModelProfile.requireId(actorId, "actorId");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        if (!actorId.equals(profile.updatedBy()) || !occurredAt.equals(profile.updatedAt())) {
            throw new IllegalArgumentException("revision actor and time must match resulting profile");
        }
    }
}
