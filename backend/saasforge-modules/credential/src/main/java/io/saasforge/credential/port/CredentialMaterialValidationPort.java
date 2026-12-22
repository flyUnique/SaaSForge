package io.saasforge.credential.port;

import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialMaterialFacts;

/** Validate concrete cryptographic formats before storage; return the material's authoritative expiry. */
@FunctionalInterface
public interface CredentialMaterialValidationPort {
    CredentialMaterialFacts validate(CredentialMaterial material);
}
