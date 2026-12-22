package io.saasforge.file.application;

import io.saasforge.security.SecurityContext;

import java.util.Objects;
import java.util.Set;

/** File ownership and the exact binding are supplied by the owning module, never a public request. */
public record ReadOwnedFileContentCommand(SecurityContext context, Long ownerTenantId, String fileCode,
        FileAccessAction action, ExpectedFileBinding expectedBinding, Set<String> allowedContentTypes) {
    public ReadOwnedFileContentCommand {
        if (ownerTenantId == null || ownerTenantId <= 0) throw new IllegalArgumentException("Positive file owner tenant required");
        Objects.requireNonNull(expectedBinding, "expectedBinding");
        var checked = new ReadFileContentForAccessCommand(context, fileCode, action, expectedBinding.bizType(),
                expectedBinding.bizId(), allowedContentTypes);
        allowedContentTypes = checked.allowedContentTypes();
    }

    ReadFileContentForAccessCommand accessCommand() {
        return new ReadFileContentForAccessCommand(context, fileCode, action, expectedBinding.bizType(),
                expectedBinding.bizId(), allowedContentTypes);
    }
}
