package io.saasforge.app.auth.external;

import io.saasforge.iam.core.directory.DirectorySourceKey;

import java.time.Instant;
import java.util.Objects;

/** Provider-neutral identity verified at the external provider boundary. */
public record ExternalLoginVerifiedIdentity(DirectorySourceKey sourceKey, String externalUuid, Instant expiresAt) {
    public ExternalLoginVerifiedIdentity {
        Objects.requireNonNull(sourceKey, "sourceKey");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (externalUuid == null || externalUuid.isBlank() || externalUuid.length() > 80
                || externalUuid.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("External identity identifier is invalid");
        }
    }
}
