package io.saasforge.fileparsing.core.workspace;

import java.time.Instant;

public record FileParseIssue(
        Long issueId,
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long stageReceiptId,
        Long groupId,
        Long candidateItemId,
        Long artifactId,
        String issueCode,
        FileParseIssueSeverity severity,
        boolean blocking,
        boolean retryable,
        String safeMessage,
        String privateDetailRef,
        String raisedByType,
        Long raisedById,
        String raisedByRef,
        Instant raisedAt
) {

    public FileParseIssue {
        requireId(issueId, "issueId");
        requireId(tenantId, "tenantId");
        requireId(sourceAppId, "sourceAppId");
        requireId(requestId, "requestId");
        requireOptionalId(stageReceiptId, "stageReceiptId");
        requireOptionalId(groupId, "groupId");
        requireOptionalId(candidateItemId, "candidateItemId");
        requireOptionalId(artifactId, "artifactId");
        requireText(issueCode, "issueCode");
        if (severity == null) {
            throw new IllegalArgumentException("severity must not be null");
        }
        if (blocking != (severity == FileParseIssueSeverity.BLOCKING)) {
            throw new IllegalArgumentException("blocking must match issue severity");
        }
        requireText(safeMessage, "safeMessage");
        FileParseWorkspaceActorValidator.requireTrustedActor(raisedByType, raisedById, raisedByRef);
        if (raisedAt == null) {
            throw new IllegalArgumentException("raisedAt must not be null");
        }
    }

    private static void requireOptionalId(Long value, String name) {
        if (value != null) {
            requireId(value, name);
        }
    }

    private static void requireId(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
