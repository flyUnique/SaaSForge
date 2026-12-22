package io.saasforge.fileparsing.core.business;

import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;

import java.util.List;
import java.util.Objects;

public record FileParseCandidateContext(
        FileParseCandidateIdentity identity,
        JsonNode sourceCandidate,
        String schemaVersion,
        int qualityScore,
        List<FileParseIssue> issues
) {

    public FileParseCandidateContext {
        identity = Objects.requireNonNull(identity, "identity must not be null");
        sourceCandidate = Objects.requireNonNull(sourceCandidate, "sourceCandidate must not be null").deepCopy();
        if (!sourceCandidate.isObject()) {
            throw new IllegalArgumentException("sourceCandidate must be an object");
        }
        if (schemaVersion == null || schemaVersion.isBlank() || !schemaVersion.equals(schemaVersion.trim())) {
            throw new IllegalArgumentException("schemaVersion must not be blank");
        }
        if (qualityScore < 0 || qualityScore > 100) {
            throw new IllegalArgumentException("qualityScore must be between 0 and 100");
        }
        issues = issues == null ? List.of() : List.copyOf(issues);
    }

    @Override
    public JsonNode sourceCandidate() {
        return sourceCandidate.deepCopy();
    }
}
