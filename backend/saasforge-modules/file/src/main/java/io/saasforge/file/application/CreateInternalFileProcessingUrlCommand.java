package io.saasforge.file.application;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

public record CreateInternalFileProcessingUrlCommand(
        Long tenantId,
        String fileCode,
        String purpose,
        Set<String> allowedContentTypes,
        ExpectedFileBinding expectedBinding,
        java.time.Instant expiresNoLaterThan
) {

    public CreateInternalFileProcessingUrlCommand(
            Long tenantId,
            String fileCode,
            String purpose,
            Set<String> allowedContentTypes
    ) {
        this(tenantId, fileCode, purpose, allowedContentTypes, null);
    }

    public CreateInternalFileProcessingUrlCommand(Long tenantId, String fileCode, String purpose, Set<String> allowedContentTypes, ExpectedFileBinding expectedBinding) {
        this(tenantId,fileCode,purpose,allowedContentTypes,expectedBinding,null);
    }

    public CreateInternalFileProcessingUrlCommand {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        if (fileCode == null || fileCode.isBlank()) throw new IllegalArgumentException("fileCode must not be blank");
        if (purpose == null || purpose.isBlank()) throw new IllegalArgumentException("purpose must not be blank");
        Set<String> requestedContentTypes = new LinkedHashSet<>(Objects.requireNonNull(allowedContentTypes, "allowedContentTypes must not be null"));
        if (requestedContentTypes.isEmpty() || requestedContentTypes.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException("allowedContentTypes must not be empty or blank");
        }
        allowedContentTypes = Set.copyOf(requestedContentTypes);
    }
}
