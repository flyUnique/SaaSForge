package io.saasforge.fileparsing.core.business;

import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Objects;

public record FileParseCandidateDraft(
        String candidateType,
        Long groupId,
        JsonNode candidatePayload,
        String sourcePointer,
        List<FileParseCandidateSourceReference> sourceReferences
) {

    public FileParseCandidateDraft {
        if (candidateType == null || candidateType.isBlank() || !candidateType.equals(candidateType.trim())) {
            throw new IllegalArgumentException("candidateType must not be blank");
        }
        if (groupId != null && groupId < 1) {
            throw new IllegalArgumentException("groupId must be positive when present");
        }
        candidatePayload = Objects.requireNonNull(candidatePayload, "candidatePayload must not be null").deepCopy();
        if (!candidatePayload.isObject()) {
            throw new IllegalArgumentException("candidatePayload must be an object");
        }
        if (sourcePointer == null || !sourcePointer.startsWith("/")) {
            throw new IllegalArgumentException("sourcePointer must be a JSON pointer");
        }
        sourceReferences = sourceReferences == null ? List.of() : List.copyOf(sourceReferences);
    }

    @Override
    public JsonNode candidatePayload() {
        return candidatePayload.deepCopy();
    }
}
