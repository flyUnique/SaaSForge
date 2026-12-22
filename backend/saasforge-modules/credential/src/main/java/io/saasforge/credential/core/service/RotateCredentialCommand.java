package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;

import java.time.Instant;
import java.util.Objects;

public record RotateCredentialCommand(CredentialScope scope, Long id, long expectedVersion,
        CredentialMaterial material, Instant expiresAt) {
    public RotateCredentialCommand {
        Objects.requireNonNull(scope, "scope");
        CredentialValues.id(id);
        Objects.requireNonNull(material, "material");
        if (expectedVersion < 0) throw new IllegalArgumentException("CREDENTIAL_CAS_INVALID");
    }
    @Override public String toString() { return "RotateCredentialCommand[REDACTED]"; }
}
