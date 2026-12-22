package io.saasforge.dataexchange.application.spreadsheet;

import java.nio.file.Path;

public record SpreadsheetTemplateStampRequest(
        Path sourcePath,
        String templateCode,
        Long templateVersionId,
        String contentDigest,
        String filenamePrefix
) {

    public SpreadsheetTemplateStampRequest {
        if (sourcePath == null) {
            throw new IllegalArgumentException("sourcePath must not be null");
        }
        if (templateCode == null || templateCode.isBlank()) {
            throw new IllegalArgumentException("templateCode must not be blank");
        }
        if (templateVersionId == null) {
            throw new IllegalArgumentException("templateVersionId must not be null");
        }
        if (contentDigest == null || contentDigest.isBlank()) {
            throw new IllegalArgumentException("contentDigest must not be blank");
        }
        if (filenamePrefix == null || filenamePrefix.isBlank()) {
            filenamePrefix = templateCode + "-" + templateVersionId;
        }
    }
}
