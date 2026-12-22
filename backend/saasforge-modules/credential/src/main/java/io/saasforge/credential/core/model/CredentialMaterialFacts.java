package io.saasforge.credential.core.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.Objects;

/** Validated, non-secret immutable facts; no secret is decrypted to select a TLS identity or describe a version. */
public record CredentialMaterialFacts(CredentialKind kind, Instant expiresAt, CredentialMaterial.SigningAlgorithm signingAlgorithm,
        CredentialMaterial.ClientAuthentication clientAuthentication, String certificateFingerprint,
        @JsonIgnore Integer symmetricSigningKeyBytes, @JsonInclude(JsonInclude.Include.NON_NULL) CredentialMaterial.CloudVendor cloudVendor) {
    public CredentialMaterialFacts(CredentialKind kind, Instant expiresAt, CredentialMaterial.SigningAlgorithm signingAlgorithm,
            CredentialMaterial.ClientAuthentication clientAuthentication, String certificateFingerprint) {
        this(kind, expiresAt, signingAlgorithm, clientAuthentication, certificateFingerprint, null, null);
    }

    public CredentialMaterialFacts(CredentialKind kind, Instant expiresAt, CredentialMaterial.SigningAlgorithm signingAlgorithm,
            CredentialMaterial.ClientAuthentication clientAuthentication, String certificateFingerprint,
            Integer symmetricSigningKeyBytes) {
        this(kind, expiresAt, signingAlgorithm, clientAuthentication, certificateFingerprint, symmetricSigningKeyBytes, null);
    }

    public CredentialMaterialFacts {
        Objects.requireNonNull(kind);
        if ((kind == CredentialKind.CLOUD_ACCESS_KEY) != (cloudVendor != null)
                || kind == CredentialKind.ROCKETMQ_ACL && expiresAt != null
                || (kind == CredentialKind.CLIENT_CERTIFICATE) != (certificateFingerprint != null)
                || certificateFingerprint != null && !certificateFingerprint.matches("[0-9a-f]{64}")
                || (kind == CredentialKind.OAUTH2_CLIENT) != (clientAuthentication != null)
                || symmetricSigningKeyBytes != null && (kind != CredentialKind.SIGNING_KEY
                        || signingAlgorithm == null || signingAlgorithm.privateKey()
                        || symmetricSigningKeyBytes < 1 || symmetricSigningKeyBytes > CredentialValues.MAX_MATERIAL_BYTES)
                || kind == CredentialKind.SIGNING_KEY && signingAlgorithm == null
                || signingAlgorithm != null && kind != CredentialKind.SIGNING_KEY && kind != CredentialKind.OAUTH2_CLIENT
                || kind == CredentialKind.OAUTH2_CLIENT && (clientAuthentication == CredentialMaterial.ClientAuthentication.PRIVATE_KEY_JWT
                        ? signingAlgorithm == null || !signingAlgorithm.privateKey() : signingAlgorithm != null)) {
            throw new IllegalArgumentException("CREDENTIAL_MATERIAL_FACTS_INVALID");
        }
    }
}
