package io.saasforge.fileparsing.core.request;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

public record FileParseSubmissionItem(
        Long id,
        Long batchId,
        Long tenantId,
        Long sourceAppId,
        int itemOrder,
        int sourceItemOrder,
        String clientFileId,
        String sourceClientFileId,
        String sourceFileCode,
        String safeFilename,
        String memberPathDigest,
        String contentType,
        long sizeBytes,
        String checksumSha256,
        String bizRole,
        String requestGroupKey,
        FileParseSubmissionItemStatus status,
        String fileCode,
        Long requestId,
        Long asyncJobId,
        String errorCode,
        String errorSummary,
        int attemptNo,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {
    public FileParseSubmissionItem {
        id = requireId(id, "id");
        batchId = requireId(batchId, "batchId");
        tenantId = requireId(tenantId, "tenantId");
        sourceAppId = requireId(sourceAppId, "sourceAppId");
        clientFileId = optionalText(clientFileId);
        sourceClientFileId = optionalText(sourceClientFileId);
        sourceFileCode = requireText(sourceFileCode, "sourceFileCode");
        safeFilename = requireText(safeFilename, "safeFilename");
        memberPathDigest = optionalDigest(memberPathDigest, "memberPathDigest");
        contentType = requireText(contentType, "contentType").toLowerCase(Locale.ROOT);
        checksumSha256 = requireDigest(checksumSha256, "checksumSha256");
        bizRole = requireText(bizRole, "bizRole");
        requestGroupKey = requireRequestGroupKey(requestGroupKey);
        status = Objects.requireNonNull(status, "status must not be null");
        fileCode = optionalText(fileCode);
        errorCode = optionalText(errorCode);
        errorSummary = optionalText(errorSummary);
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (itemOrder < 0 || sourceItemOrder < 0 || sizeBytes < 0 || attemptNo < 0 || versionNo < 0) {
            throw new IllegalArgumentException("submission item numeric fields must not be negative");
        }
        if (status == FileParseSubmissionItemStatus.ACCEPTED
                && (fileCode == null || requestId == null || asyncJobId == null)) {
            throw new IllegalArgumentException("accepted submission item must reference file, request and job");
        }
        if (status == FileParseSubmissionItemStatus.FAILED && errorCode == null) {
            throw new IllegalArgumentException("failed submission item must have an error code");
        }
    }

    public FileParseSubmissionItem submitting(Instant now) {
        return copy(FileParseSubmissionItemStatus.SUBMITTING, fileCode, null, null, null, null,
                attemptNo + 1, now);
    }

    public FileParseSubmissionItem materialized(String createdFileCode, Instant now) {
        return copy(status, requireText(createdFileCode, "fileCode"), requestId, asyncJobId,
                errorCode, errorSummary, attemptNo, now);
    }

    public FileParseSubmissionItem accepted(String acceptedFileCode, Long acceptedRequestId, Long acceptedJobId, Instant now) {
        return copy(FileParseSubmissionItemStatus.ACCEPTED, requireText(acceptedFileCode, "fileCode"),
                requireId(acceptedRequestId, "requestId"), requireId(acceptedJobId, "asyncJobId"),
                null, null, attemptNo, now);
    }

    public FileParseSubmissionItem failed(String code, String summary, Instant now) {
        return copy(FileParseSubmissionItemStatus.FAILED, fileCode, requestId, asyncJobId,
                requireText(code, "errorCode"), requireText(summary, "errorSummary"), attemptNo, now);
    }

    private FileParseSubmissionItem copy(
            FileParseSubmissionItemStatus nextStatus,
            String nextFileCode,
            Long nextRequestId,
            Long nextJobId,
            String nextErrorCode,
            String nextErrorSummary,
            int nextAttemptNo,
            Instant now
    ) {
        return new FileParseSubmissionItem(
                id, batchId, tenantId, sourceAppId, itemOrder, sourceItemOrder, clientFileId,
                sourceClientFileId, sourceFileCode, safeFilename, memberPathDigest, contentType, sizeBytes,
                checksumSha256, bizRole, requestGroupKey, nextStatus, nextFileCode, nextRequestId, nextJobId,
                nextErrorCode, nextErrorSummary, nextAttemptNo, createdAt,
                Objects.requireNonNull(now, "now must not be null"), versionNo + 1
        );
    }

    private static Long requireId(Long value, String name) {
        if (value == null || value < 1) throw new IllegalArgumentException(name + " must be positive");
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return value.trim();
    }

    private static String optionalText(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String optionalDigest(String value, String name) {
        return value == null ? null : requireDigest(value, name);
    }

    private static String requireDigest(String value, String name) {
        String digest = requireText(value, name).toLowerCase(Locale.ROOT);
        if (!digest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException(name + " must be SHA-256");
        return digest;
    }

    private static String requireRequestGroupKey(String value) {
        String key = requireText(value, "requestGroupKey").toLowerCase(Locale.ROOT);
        if (!key.matches("[a-z0-9][a-z0-9._-]{0,127}")) {
            throw new IllegalArgumentException("requestGroupKey has an invalid format");
        }
        return key;
    }
}
