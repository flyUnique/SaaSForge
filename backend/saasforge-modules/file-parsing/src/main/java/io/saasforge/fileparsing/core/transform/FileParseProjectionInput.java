package io.saasforge.fileparsing.core.transform;

import tools.jackson.databind.JsonNode;
import java.util.List;
import java.util.Objects;

/** Already verified candidate content; deliberately contains no production execution identities. */
public record FileParseProjectionInput(List<Candidate> candidates, JsonNode parameters,
        List<FileParseTransformEngine.Problem> retainedProblems) {
    public FileParseProjectionInput {
        candidates = candidates.stream().sorted(java.util.Comparator.comparing(Candidate::rootCode)).toList();
        parameters = Objects.requireNonNull(parameters).deepCopy();
        retainedProblems = List.copyOf(retainedProblems);
        if (candidates.isEmpty() || candidates.stream().map(Candidate::rootCode).distinct().count() != candidates.size()
                || !parameters.isObject()) throw new IllegalArgumentException("pure input requires distinct stable roots and object parameters");
    }
    @Override public JsonNode parameters() { return parameters.deepCopy(); }

    public record Candidate(String rootCode, List<String> sourceRefs, JsonNode value) {
        public Candidate {
            if (rootCode == null || !rootCode.matches("[A-Za-z0-9_.:-]{1,160}") || value == null || !value.isObject())
                throw new IllegalArgumentException("pure candidate requires its stable root and object value");
            sourceRefs = List.copyOf(sourceRefs);
            if (sourceRefs.stream().anyMatch(ref -> ref == null || !ref.matches("(artifact|tool-debug-artifact):[1-9][0-9]{0,18}")))
                throw new IllegalArgumentException("pure candidate sources must be verified artifact references");
            value = value.deepCopy();
        }
        @Override public JsonNode value() { return value.deepCopy(); }
    }
}
