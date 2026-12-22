package io.saasforge.fileparsing.core.stage;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public record FileParseOutputUpload(
        String fileCode,
        String artifactRole,
        URI uploadUrl,
        String method,
        Map<String, String> uploadHeaders,
        List<String> allowedContentTypes,
        long maximumBytes,
        boolean required,
        String slotCode,
        Instant expiresAt
) {

    private static final Set<String> ALLOWED_METHODS = Set.of("PUT", "POST");

    public FileParseOutputUpload(
            String fileCode,
            String artifactRole,
            URI uploadUrl,
            String method,
            Map<String, String> uploadHeaders,
            List<String> allowedContentTypes,
            long maximumBytes,
            Instant expiresAt
    ) {
        this(
                fileCode,
                artifactRole,
                uploadUrl,
                method,
                uploadHeaders,
                allowedContentTypes,
                maximumBytes,
                true,
                artifactRole == null ? null : artifactRole.toLowerCase(Locale.ROOT).replace('_', '-'),
                expiresAt
        );
    }

    public FileParseOutputUpload {
        FileParseStageContractValidation.requireText(fileCode, "fileCode");
        FileParseStageContractValidation.requireText(artifactRole, "artifactRole");
        FileParseStageContractValidation.requireHttpUri(uploadUrl, "uploadUrl");
        method = FileParseStageContractValidation.requireText(method, "method").toUpperCase(Locale.ROOT);
        if (!ALLOWED_METHODS.contains(method)) {
            throw new IllegalArgumentException("method must be PUT or POST");
        }
        uploadHeaders = FileParseStageContractValidation.copyStringMap(uploadHeaders, "uploadHeaders");
        allowedContentTypes = FileParseStageContractValidation.copyStringList(
                allowedContentTypes,
                "allowedContentTypes"
        );
        FileParseStageContractValidation.requirePositiveLong(maximumBytes, "maximumBytes");
        slotCode = FileParseStageContractValidation.requireText(slotCode, "slotCode");
        FileParseStageContractValidation.requireInstant(expiresAt, "expiresAt");
    }
}
