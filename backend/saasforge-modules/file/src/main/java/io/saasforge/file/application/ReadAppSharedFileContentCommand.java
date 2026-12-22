package io.saasforge.file.application;

import io.saasforge.security.SecurityContext;
import java.util.Objects;
import java.util.Set;

/** Owner and binding must come from trusted App-shared metadata; the caller context remains unchanged. */
public record ReadAppSharedFileContentCommand(SecurityContext context, Long ownerTenantId, String fileCode,
        FileAccessAction action, ExpectedFileBinding expectedBinding, Set<String> allowedContentTypes) {
    public ReadAppSharedFileContentCommand {
        if (ownerTenantId == null || ownerTenantId <= 0) throw new IllegalArgumentException("Positive file owner tenant required");
        Objects.requireNonNull(expectedBinding, "expectedBinding");
        var validated = new ReadFileContentForAccessCommand(context, fileCode, action, expectedBinding.bizType(),
                expectedBinding.bizId(), allowedContentTypes);
        allowedContentTypes = validated.allowedContentTypes();
    }

    ReadFileContentForAccessCommand accessCommand() {
        return new ReadFileContentForAccessCommand(context, fileCode, action, expectedBinding.bizType(), expectedBinding.bizId(), allowedContentTypes);
    }
}
