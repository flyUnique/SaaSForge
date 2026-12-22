package io.saasforge.fileparsing.application.checkpoint;

import io.saasforge.security.SecurityContext;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record ConfirmFileParseCheckpointCommand(
        SecurityContext context,
        Long requestId,
        Long checkpointId,
        long checkpointVersionNo,
        List<ConfirmedGroup> confirmedGroups,
        List<Long> confirmedArtifactOrder,
        List<String> riskAcknowledgements,
        String comment
) {

    public ConfirmFileParseCheckpointCommand {
        context = Objects.requireNonNull(context, "context must not be null");
        requestId = requireId(requestId, "requestId");
        checkpointId = requireId(checkpointId, "checkpointId");
        if (checkpointVersionNo < 0) {
            throw new IllegalArgumentException("checkpointVersionNo must not be negative");
        }
        confirmedGroups = confirmedGroups == null ? List.of() : List.copyOf(confirmedGroups);
        confirmedArtifactOrder = normalizeIds(confirmedArtifactOrder, "confirmedArtifactOrder");
        riskAcknowledgements = normalizeTextList(riskAcknowledgements, "riskAcknowledgements");
        comment = optionalText(comment, "comment");
    }

    public record ConfirmedGroup(String groupCode, List<Long> artifactIds) {

        public ConfirmedGroup {
            groupCode = requireText(groupCode, "groupCode");
            artifactIds = normalizeIds(artifactIds, "artifactIds");
            if (artifactIds.isEmpty()) {
                throw new IllegalArgumentException("artifactIds must not be empty");
            }
        }
    }

    private static List<Long> normalizeIds(List<Long> values, String fieldName) {
        if (values == null) {
            return List.of();
        }
        Set<Long> unique = new LinkedHashSet<>();
        for (Long value : values) {
            unique.add(requireId(value, fieldName));
        }
        if (unique.size() != values.size()) {
            throw new IllegalArgumentException(fieldName + " must not contain duplicate ids");
        }
        return List.copyOf(unique);
    }

    private static List<String> normalizeTextList(List<String> values, String fieldName) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .map(value -> requireText(value, fieldName))
                .toList();
    }

    private static Long requireId(Long value, String fieldName) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return value;
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    private static String optionalText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > 1000) {
            throw new IllegalArgumentException(fieldName + " must not exceed 1000 characters");
        }
        return trimmed;
    }
}
