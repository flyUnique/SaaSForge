package io.saasforge.credential.core.model;

import io.saasforge.common.crypto.Sha256Digests;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Stable cryptographic identity for one scoped immutable certificate material version. */
public record CredentialTlsIdentityReference(CredentialScope scope, Long credentialId, long materialVersion, String certificateFingerprint) {
    public CredentialTlsIdentityReference {
        Objects.requireNonNull(scope); CredentialValues.id(credentialId); CredentialValues.positiveVersion(materialVersion);
        if (certificateFingerprint == null || !certificateFingerprint.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("CREDENTIAL_TLS_IDENTITY_INVALID");
    }
    public static CredentialTlsIdentityReference from(CredentialRecord root, String fingerprint) {
        if (root.kind() != CredentialKind.CLIENT_CERTIFICATE) throw new IllegalArgumentException("CREDENTIAL_TLS_IDENTITY_INVALID");
        return new CredentialTlsIdentityReference(root.scope(), root.id(), root.currentVersion(), fingerprint);
    }
    public String value() {
        return Sha256Digests.bytes(("credential-tls:v1|" + scope.appId() + "|" + scope.tenantId() + "|" + credentialId + "|" + materialVersion + "|" + certificateFingerprint)
                .getBytes(StandardCharsets.UTF_8));
    }
}
