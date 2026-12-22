package io.saasforge.file.application;

import java.util.Objects;
import java.util.Set;

/** Internal execution reads an exact binding in its runtime tenant and App. */
public record ReadReferencedInternalFileCommand(InternalFileExecutionContext context, Long runtimeTenantId,
        InternalFileReference reference, ExpectedFileBinding expectedBinding, String purpose, Set<String> allowedContentTypes) {
    public ReadReferencedInternalFileCommand {
        Objects.requireNonNull(context, "context");
        if (runtimeTenantId == null || runtimeTenantId <= 0) throw new IllegalArgumentException("Positive runtime tenant required");
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(expectedBinding, "expectedBinding");
        if (purpose == null || !purpose.matches("[a-z][a-z0-9_]{0,63}")) throw new IllegalArgumentException("Explicit file purpose required");
        allowedContentTypes = Set.copyOf(Objects.requireNonNull(allowedContentTypes, "allowedContentTypes"));
    }
}
