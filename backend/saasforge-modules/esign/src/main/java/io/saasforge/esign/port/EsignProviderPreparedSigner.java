package io.saasforge.esign.port;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

public record EsignProviderPreparedSigner(
        String signerKey,
        String providerSignerId,
        String providerAccountId,
        String providerOrganizationId,
        URI signUrl,
        Instant signUrlExpiresAt
) {

    public EsignProviderPreparedSigner {
        requireText(signerKey, "signerKey must not be blank");
        Objects.requireNonNull(signUrl, "signUrl must not be null");
        Objects.requireNonNull(signUrlExpiresAt, "signUrlExpiresAt must not be null");
        if (!signUrl.isAbsolute()) {
            throw new IllegalArgumentException("signUrl must be absolute");
        }
    }

    @Override
    public String toString() {
        return "EsignProviderPreparedSigner[signerKey=" + signerKey
                + ", providerSignerId=" + providerSignerId
                + ", providerAccountId=" + providerAccountId
                + ", providerOrganizationId=" + providerOrganizationId
                + ", signUrl=<redacted>"
                + ", signUrlExpiresAt=" + signUrlExpiresAt + "]";
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
