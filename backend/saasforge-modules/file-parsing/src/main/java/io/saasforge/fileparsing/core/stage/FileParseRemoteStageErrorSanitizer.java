package io.saasforge.fileparsing.core.stage;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public final class FileParseRemoteStageErrorSanitizer {

    private static final String REMOTE_FAILED = "REMOTE_FAILED";
    private static final String REMOTE_REJECTED = "REMOTE_REJECTED";

    private static final Map<String, String> SAFE_MESSAGES = Map.ofEntries(
            Map.entry(REMOTE_FAILED, "managed function stage failed"),
            Map.entry(REMOTE_REJECTED, "managed function invocation was rejected"),
            Map.entry("REMOTE_TIMEOUT", "managed function stage timed out"),
            Map.entry("FILE_PARSE_ARCHIVE_DAMAGED", "archive cannot be read"),
            Map.entry("FILE_PARSE_ARCHIVE_MEMBER_TOO_LARGE", "archive member exceeds policy"),
            Map.entry("FILE_PARSE_ARCHIVE_NESTED_DEPTH_EXCEEDED", "archive nested depth exceeds policy"),
            Map.entry("FILE_PARSE_ARCHIVE_TOO_MANY_MEMBERS", "archive member count exceeds policy"),
            Map.entry("FILE_PARSE_ARCHIVE_TOTAL_SIZE_EXCEEDED", "archive total size exceeds policy"),
            Map.entry("FILE_PARSE_ARCHIVE_UNSAFE_PATH", "archive member path is unsafe"),
            Map.entry("FILE_PARSE_ARCHIVE_UNSUPPORTED_MEMBER_TYPE", "archive member content type is not supported"),
            Map.entry("FILE_PARSE_IMAGE_DAMAGED", "image cannot be read"),
            Map.entry("FILE_PARSE_IMAGE_NORMALIZE_FAILED", "image normalization failed"),
            Map.entry("FILE_PARSE_IMAGE_PIXEL_LIMIT_EXCEEDED", "image pixel count exceeds policy"),
            Map.entry("FILE_PARSE_IMAGE_SOURCE_PIXEL_LIMIT_EXCEEDED", "source image pixel count exceeds policy"),
            Map.entry("FILE_PARSE_PDF_DAMAGED", "PDF cannot be read"),
            Map.entry("FILE_PARSE_PDF_ENCRYPTED", "encrypted PDF is not supported"),
            Map.entry("FILE_PARSE_PDF_PAGE_LIMIT_EXCEEDED", "PDF page count exceeds policy"),
            Map.entry("FILE_PARSE_PDF_RENDER_FAILED", "PDF rendering failed"),
            Map.entry("FILE_PARSE_PDF_RENDER_REQUIRES_REMOTE", "PDF rendering requires remote execution"),
            Map.entry("FILE_PARSE_PDF_RENDER_TIMEOUT", "PDF rendering timed out"),
            Map.entry(
                    "FILE_PARSE_PREPROCESS_UNSUPPORTED_CONTENT_TYPE",
                    "file parse preprocess input content type is not supported"
            )
    );

    private FileParseRemoteStageErrorSanitizer() {
    }

    public static FileParseSafeError invocationFailure(String remoteCode, boolean retryable) {
        return sanitize(remoteCode, retryable, REMOTE_FAILED);
    }

    public static FileParseSafeError invocationRejected(String remoteCode, boolean retryable) {
        return sanitize(remoteCode, retryable, REMOTE_REJECTED);
    }

    public static FileParseSafeError completionFailure(FileParseSafeError remoteError) {
        if (remoteError == null) {
            return sanitize(null, false, REMOTE_FAILED);
        }
        return sanitize(remoteError.code(), remoteError.retryable(), REMOTE_FAILED);
    }

    public static StageCompletion sanitizeFailedCompletion(StageCompletion completion) {
        if (completion.status() != FileParseStageOutcome.FAILED) {
            return completion;
        }
        FileParseSafeError safeError = completionFailure(completion.safeError());
        return StageCompletion.failed(
                completion.invocationCode(),
                completion.requestId(),
                completion.stageCode(),
                completion.stageAttempt(),
                safeError,
                failureMetrics(safeError)
        );
    }

    public static Map<String, Object> failureMetrics(FileParseSafeError safeError) {
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("errorCode", safeError.code());
        metrics.put("retryable", safeError.retryable());
        return Map.copyOf(metrics);
    }

    private static FileParseSafeError sanitize(String remoteCode, boolean retryable, String fallbackCode) {
        String candidateCode = canonicalCode(remoteCode);
        String safeCode = SAFE_MESSAGES.containsKey(candidateCode) ? candidateCode : fallbackCode;
        return new FileParseSafeError(safeCode, SAFE_MESSAGES.get(safeCode), retryable);
    }

    private static String canonicalCode(String remoteCode) {
        if (remoteCode == null || remoteCode.isBlank()) {
            return "";
        }
        String normalized = remoteCode.trim().toUpperCase(Locale.ROOT);
        if (!normalized.matches("[A-Z0-9_]+")) {
            return "";
        }
        return normalized;
    }
}
