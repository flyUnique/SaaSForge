package io.saasforge.credential.core.model;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Instant;
import java.util.Objects;

public record CredentialAction(Long id, CredentialScope scope, Long credentialId, CredentialActionType type,
        Long fromMaterialVersion, Long toMaterialVersion, MetadataMaintenanceActor actor, Instant occurredAt) {
    public CredentialAction {
        CredentialValues.id(id);
        Objects.requireNonNull(scope, "scope");
        CredentialValues.id(credentialId);
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
