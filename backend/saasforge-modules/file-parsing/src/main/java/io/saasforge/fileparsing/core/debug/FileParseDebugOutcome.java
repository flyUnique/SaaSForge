package io.saasforge.fileparsing.core.debug;

import io.saasforge.fileparsing.core.transform.FileParseProjectionBounds;
import io.saasforge.fileparsing.core.transform.FileParseProjectionDescriptor;
import io.saasforge.fileparsing.core.transform.FileParseTransformEngine;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;

/** Debug-only values and evidence; deliberately contains no production acceptance witness. */
public record FileParseDebugOutcome(String completeness, List<Candidate> candidates, List<Issue> issues,
        List<FileParseTransformEngine.Trace> transformations, FileParseGoldenComparator.Counts counts,
        List<JsonNode> diagnostics, List<Decision> decisions) {
    public FileParseDebugOutcome(String completeness, List<Candidate> candidates, List<Issue> issues,
            List<FileParseTransformEngine.Trace> transformations, FileParseGoldenComparator.Counts counts) {
        this(completeness, candidates, issues, transformations, counts, List.of(), List.of());
    }
    /** One group decision, explicitly associated with the actual frozen calls evaluated in that group. */
    public record Decision(String rootCode, String location, List<String> callLocations, String strategyCode, String state,String errorCode) {
        public Decision {
            callLocations = List.copyOf(callLocations);
            if (callLocations.isEmpty() || callLocations.size()>20_000 || !callLocations.contains(location)
                    || callLocations.stream().anyMatch(String::isBlank) || callLocations.stream().distinct().count()!=callLocations.size())
                throw new IllegalArgumentException("debug decision call association invalid");
        }
    }
    public FileParseDebugOutcome withDiagnostics(List<JsonNode> evidence, List<Decision> timeline) {
        return new FileParseDebugOutcome(completeness, candidates, issues, transformations, counts, evidence, timeline);
    }
    public record Candidate(String rootCode, Long sourceGroupId, List<String> sourceRefs, JsonNode value, JsonNode evidence) {
        public Candidate {
            sourceRefs = List.copyOf(sourceRefs); value = value.deepCopy(); evidence = evidence.deepCopy();
            FileParseProjectionBounds.requireContent(value,FileParseProjectionDescriptor.Limits.DEFAULT);
        }
        @Override public JsonNode value() { return value.deepCopy(); }
        @Override public JsonNode evidence() { return evidence.deepCopy(); }
    }
    public record Issue(String rootCode, String code, String path, String message, boolean blocking) { }
    public FileParseDebugOutcome {
        if (!List.of("PARTIAL_DEBUG","COMPLETE_SELECTED_ROOTS").contains(completeness)) throw new IllegalArgumentException("debug completeness required");
        diagnostics = diagnostics.stream().map(JsonNode::deepCopy).toList(); decisions = List.copyOf(decisions);
        if (diagnostics.size() > 20_000 || decisions.size() > 20_000) throw new IllegalArgumentException("debug diagnostics budget exceeded");
        candidates = List.copyOf(candidates); issues = List.copyOf(issues); transformations = List.copyOf(transformations);
        if (issues.size() > 10_000 || transformations.size() > 10_000) throw new IllegalArgumentException("debug evidence budget exceeded");
    }
    @Override public List<JsonNode> diagnostics() { return diagnostics.stream().map(JsonNode::deepCopy).toList(); }
    public JsonNode toJson() {
        var value = new JsonMapper().valueToTree(this);
        FileParseProjectionBounds.requireEnvelope(value,FileParseProjectionDescriptor.Limits.DEFAULT);
        return value;
    }
}
