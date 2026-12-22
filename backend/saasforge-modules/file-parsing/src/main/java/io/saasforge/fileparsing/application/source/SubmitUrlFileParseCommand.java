package io.saasforge.fileparsing.application.source;

import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.security.SecurityContext;
import java.net.URI;
import java.util.Objects;

public record SubmitUrlFileParseCommand(SecurityContext context, String profileCode, FileParseBusinessReference businessReference,
        String idempotencyKey, String safeFilename, URI sourceUrl) {
    public SubmitUrlFileParseCommand {
        Objects.requireNonNull(context); Objects.requireNonNull(businessReference); Objects.requireNonNull(sourceUrl);
        if (context.sessionId() == null || profileCode == null || profileCode.isBlank() || idempotencyKey == null || idempotencyKey.isBlank()
                || sourceUrl.toASCIIString().length() > 8192 || safeFilename == null || safeFilename.isBlank() || !safeFilename.matches("[^/\\\\\\r\\n]{1,200}")) {
            throw new IllegalArgumentException("URL intake requires trusted session, profile, idempotency key and safe filename");
        }
    }
    @Override public String toString() {
        return "SubmitUrlFileParseCommand[profileCode=" + profileCode + ", sourceUrl=<redacted>]";
    }
}
