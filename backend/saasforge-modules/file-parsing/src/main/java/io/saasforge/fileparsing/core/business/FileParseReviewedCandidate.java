package io.saasforge.fileparsing.core.business;

import io.saasforge.common.json.JsonValues;
import java.util.List;
import java.util.Map;

public record FileParseReviewedCandidate(
        FileParseCandidateIdentity identity,
        Map<String, Object> candidate,
        List<String> changedPaths
) {

    public FileParseReviewedCandidate {
        identity = java.util.Objects.requireNonNull(identity, "identity must not be null");
        candidate = candidate == null ? Map.of() : JsonValues.immutableJsonMap(candidate, "candidate");
        changedPaths = changedPaths == null ? List.of() : List.copyOf(changedPaths);
    }
}
