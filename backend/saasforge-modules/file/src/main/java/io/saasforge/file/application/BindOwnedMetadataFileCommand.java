package io.saasforge.file.application;

import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;
import java.util.Objects;

/** Qualified material input for an actual native publication, never a public upload command. Version authority and business binding identity are explicit and distinct. */
public record BindOwnedMetadataFileCommand(SecurityContext context, NativeMetadataOwner metadataOwner,
        NativeInstallationReference installationReference, String bizType, Long nativeVersionId, Long nativeResourceId, String bizRole,
        Long fileOwnerTenantId, Long fileId, String fileCode, String filename, String contentType,
        long sizeBytes, String checksumSha256, ExpectedFileBinding materialBinding) {
    public BindOwnedMetadataFileCommand {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(metadataOwner, "metadataOwner");
        Objects.requireNonNull(installationReference, "installationReference");
        Objects.requireNonNull(materialBinding, "materialBinding");
        if (!context.appId().equals(metadataOwner.appId())) throw new IllegalArgumentException("Publication App mismatch");
        if (nativeVersionId == null || nativeVersionId <= 0 || nativeResourceId == null || nativeResourceId <= 0 || fileOwnerTenantId == null || fileOwnerTenantId <= 0
                || fileId == null || fileId <= 0 || sizeBytes < 0) throw new IllegalArgumentException("Positive native file identity required");
        if (bizType == null || bizType.isBlank() || bizRole == null || bizRole.isBlank() || fileCode == null || fileCode.isBlank()
                || filename == null || filename.isBlank() || contentType == null || contentType.isBlank()
                || checksumSha256 == null || !checksumSha256.matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException("Exact native file descriptor required");
    }
}
