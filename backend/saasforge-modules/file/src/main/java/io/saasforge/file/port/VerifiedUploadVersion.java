package io.saasforge.file.port;

import java.util.Objects;

/** Metadata verified from the bytes of one immutable provider version. */
public record VerifiedUploadVersion(ObjectMetadata metadata, String objectVersion,
        StorageManagedCredentialPort.CredentialRevision credentialRevision) {
    public VerifiedUploadVersion(ObjectMetadata metadata, String objectVersion) {
        this(metadata, objectVersion, null);
    }

    public VerifiedUploadVersion {
        Objects.requireNonNull(metadata, "metadata");
        if (objectVersion == null || objectVersion.isBlank() || objectVersion.length() > 160
                || "null".equalsIgnoreCase(objectVersion)) {
            throw new IllegalArgumentException("Immutable object version required");
        }
    }
}
