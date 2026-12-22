package io.saasforge.credential.core.model;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Instant;
import java.util.Objects;

public record CredentialVersion(Long id, CredentialScope scope, Long credentialId, long materialVersion,
        CredentialKind kind, Instant expiresAt, MetadataMaintenanceActor actor, Instant createdAt, CredentialMaterialFacts materialFacts) {
    public CredentialVersion {
        CredentialValues.id(id);
        Objects.requireNonNull(scope, "scope");
        CredentialValues.id(credentialId);
        CredentialValues.positiveVersion(materialVersion);
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(materialFacts, "materialFacts");
        if (materialFacts.kind() != kind || materialFacts.expiresAt() != null && (expiresAt == null || expiresAt.isAfter(materialFacts.expiresAt()))) {
            throw new IllegalArgumentException("CREDENTIAL_VERSION_FACTS_INVALID");
        }
    }
}
