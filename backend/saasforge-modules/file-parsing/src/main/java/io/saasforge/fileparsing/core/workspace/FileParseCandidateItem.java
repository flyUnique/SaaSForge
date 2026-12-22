package io.saasforge.fileparsing.core.workspace;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Instant;
import java.util.Map;

public record FileParseCandidateItem(
        Long candidateItemId,
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long profileVersionId,
        Long resultId,
        Long groupId,
        String itemCode,
        String schemaVersion,
        JsonNode candidatePayload,
        String candidateDigest,
        Integer qualityScore,
        int issueCount,
        int blockingIssueCount,
        FileParseCandidateItemState state,
        Map<String, Object> safeSummary,
        long versionNo,
        String createdByType,
        Long createdById,
        String createdByRef,
        Instant createdAt,
        String updatedByType,
        Long updatedById,
        String updatedByRef,
        Instant updatedAt,
        Instant redactedAt
) {

    public FileParseCandidateItem {
        requireId(candidateItemId, "candidateItemId");
        requireId(tenantId, "tenantId");
        requireId(sourceAppId, "sourceAppId");
        requireId(requestId, "requestId");
        requireId(profileVersionId, "profileVersionId");
        if (resultId != null) {
            requireId(resultId, "resultId");
        }
        if (groupId != null) {
            requireId(groupId, "groupId");
        }
        requireText(itemCode, "itemCode");
        requireText(schemaVersion, "schemaVersion");
        candidatePayload = candidatePayload == null ? JsonNodeFactory.instance.objectNode() : candidatePayload.deepCopy();
        requireText(candidateDigest, "candidateDigest");
        if (qualityScore != null && (qualityScore < 0 || qualityScore > 100)) {
            throw new IllegalArgumentException("qualityScore must be between 0 and 100");
        }
        if (issueCount < 0 || blockingIssueCount < 0 || versionNo < 0) {
            throw new IllegalArgumentException("candidate counts and versionNo must not be negative");
        }
        if (state == null) {
            throw new IllegalArgumentException("state must not be null");
        }
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        FileParseWorkspaceActorValidator.requireTrustedActor(createdByType, createdById, createdByRef);
        FileParseWorkspaceActorValidator.requireTrustedActor(updatedByType, updatedById, updatedByRef);
        if (createdAt == null || updatedAt == null) {
            throw new IllegalArgumentException("candidate timestamps must not be null");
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
