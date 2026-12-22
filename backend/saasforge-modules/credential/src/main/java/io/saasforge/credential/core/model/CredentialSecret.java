package io.saasforge.credential.core.model;

import io.saasforge.security.crypto.EncryptedCredential;

import java.time.Instant;
import java.util.Objects;

public record CredentialSecret(Long id, CredentialScope scope, Long credentialId, Long versionId,
        long materialVersion, EncryptedCredential envelope, long wrapVersion, Instant destroyAfter) {
    public CredentialSecret {
        CredentialValues.id(id);
        Objects.requireNonNull(scope, "scope");
        CredentialValues.id(credentialId);
        CredentialValues.id(versionId);
        CredentialValues.positiveVersion(materialVersion);
        Objects.requireNonNull(envelope, "envelope");
        if (wrapVersion < 0) throw new IllegalArgumentException("CREDENTIAL_WRAP_VERSION_INVALID");
    }

    @Override public String toString() { return "CredentialSecret[id=" + id + ",REDACTED]"; }
}
