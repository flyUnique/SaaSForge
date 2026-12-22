package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;

import java.time.Instant;
import java.util.Objects;

public record CreateCredentialCommand(CredentialScope scope, String code, String name,
        CredentialMaterial material, Instant expiresAt) {
    public CreateCredentialCommand {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(material, "material");
    }
    @Override public String toString() { return "CreateCredentialCommand[REDACTED]"; }
}
