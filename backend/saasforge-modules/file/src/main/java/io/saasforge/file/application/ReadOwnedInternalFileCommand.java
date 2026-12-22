package io.saasforge.file.application;

import java.util.Objects;
import java.util.Set;

/** A trusted native adapter resolves the physical owner; the execution retains its runtime tenant. */
public record ReadOwnedInternalFileCommand(
        InternalFileExecutionContext context,
        Long runtimeTenantId,
        Long ownerTenantId,
        String fileCode,
        ExpectedFileBinding expectedBinding,
        Set<String> allowedContentTypes,
        String purpose
) {
    public ReadOwnedInternalFileCommand(InternalFileExecutionContext context, Long runtimeTenantId, Long ownerTenantId,
            String fileCode, ExpectedFileBinding expectedBinding, Set<String> allowedContentTypes) {
        this(context, runtimeTenantId, ownerTenantId, fileCode, expectedBinding, allowedContentTypes, null);
    }

    public ReadOwnedInternalFileCommand {
        Objects.requireNonNull(context, "context");
        if (runtimeTenantId == null || runtimeTenantId <= 0 || ownerTenantId == null || ownerTenantId <= 0) {
            throw new IllegalArgumentException("Positive runtime and owner tenants required");
        }
        if (fileCode == null || fileCode.isBlank()) {
            throw new IllegalArgumentException("Exact file code required");
        }
        Objects.requireNonNull(expectedBinding, "expectedBinding");
        if (purpose != null && !purpose.matches("[a-z][a-z0-9_]{0,63}")) {
            throw new IllegalArgumentException("Invalid internal file purpose");
        }
        allowedContentTypes = Set.copyOf(Objects.requireNonNull(allowedContentTypes, "allowedContentTypes"));
    }
}
