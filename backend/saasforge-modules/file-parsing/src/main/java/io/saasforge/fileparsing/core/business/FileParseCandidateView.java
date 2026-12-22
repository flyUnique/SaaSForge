package io.saasforge.fileparsing.core.business;

import io.saasforge.common.json.JsonValues;
import java.util.List;
import java.util.Map;

public record FileParseCandidateView(
        FileParseCandidateIdentity identity,
        Map<String, Object> candidate,
        List<FileParseBusinessIssue> issues,
        int qualityScore
) {

    public FileParseCandidateView {
        identity = java.util.Objects.requireNonNull(identity, "identity must not be null");
        candidate = candidate == null ? Map.of() : JsonValues.immutableJsonMap(candidate, "candidate");
        issues = issues == null ? List.of() : List.copyOf(issues);
        if (qualityScore < 0 || qualityScore > 100) {
            throw new IllegalArgumentException("qualityScore must be between 0 and 100");
        }
    }
}
