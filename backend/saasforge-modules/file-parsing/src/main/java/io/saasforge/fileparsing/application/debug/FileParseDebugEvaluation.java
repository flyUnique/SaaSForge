package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugOutcome;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import io.saasforge.fileparsing.core.debug.FileParseGoldenComparator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/** Golden compares unchanged candidate values; counts and evidence remain independent facts. */
public final class FileParseDebugEvaluation {
    private final FileParseGoldenComparator comparator;
    private final ObjectMapper json;
    public FileParseDebugEvaluation(FileParseGoldenComparator comparator, ObjectMapper json) {
        this.comparator = comparator; this.json = json;
    }
    public record Result(FileParseGoldenComparator.Status status, String errorCode, JsonNode output, JsonNode diff) { }
    public static JsonNode value(FileParseDebugOutcome outcome) {
        if (outcome.candidates().size() == 1) return outcome.candidates().getFirst().value();
        var array = JsonNodeFactory.instance.arrayNode();
        outcome.candidates().forEach(candidate -> array.add(candidate.value()));
        return array;
    }
    public Result evaluate(JsonNode expected, FileParseGoldenAssertions assertions,
            FileParseDebugOutcome baseline, FileParseDebugOutcome candidate) {
        var candidateResult = comparator.compare(expected, value(candidate), assertions, error(candidate), candidate.counts());
        var output = json.createObjectNode();
        output.set("candidate", publicOutcome(candidate));
        output.set("candidateValue", value(candidate));
        var diff = json.createObjectNode();
        diff.put("schemaVersion", "file-parse-debug-diff/v2");
        diff.set("candidateGolden", json.valueToTree(candidateResult));
        var status = candidateResult.status();
        String error = candidateResult.errorCode();
        if (baseline != null) {
            output.set("baseline", publicOutcome(baseline)); output.set("baselineValue", value(baseline));
            var baselineResult = comparator.compare(expected, value(baseline), assertions, error(baseline), baseline.counts());
            diff.set("baselineGolden", json.valueToTree(baselineResult));
            if (error(baseline) == null && error(candidate) == null)
                diff.set("baselineCandidate", json.valueToTree(comparator.compare(value(baseline), value(candidate), FileParseGoldenAssertions.exact(), null)));
            if (baselineResult.status() == FileParseGoldenComparator.Status.ERROR) {
                status = FileParseGoldenComparator.Status.ERROR; error = baselineResult.errorCode();
            }
        }
        return new Result(status, error, output, diff);
    }
    private JsonNode publicOutcome(FileParseDebugOutcome outcome) {
        var envelope=outcome.toJson();
        for (int i=0;i<outcome.candidates().size();i++) {
            var candidate=(tools.jackson.databind.node.ObjectNode)envelope.path("candidates").get(i);
            Long group=outcome.candidates().get(i).sourceGroupId();
            if (group!=null) candidate.put("sourceGroupId",group.toString());
            stringifyEvidenceReferences(candidate.path("evidence"));
        }
        return envelope;
    }
    /** Only known provenance positions are converted; arbitrary candidate value and user field IDs stay unchanged. */
    private static void stringifyEvidenceReferences(JsonNode node) {
        if (node.isArray()) { node.forEach(FileParseDebugEvaluation::stringifyEvidenceReferences); return; }
        if (!node.isObject()) return;
        var object=(tools.jackson.databind.node.ObjectNode)node;
        for (String name:java.util.List.of("artifactId","producerUnitId","sourceArtifactId","debugRawFileId","debugInputFileId","aiInvocationId"))
            if (object.path(name).isIntegralNumber()) object.put(name,object.path(name).asString());
        if (object.path("sourceRefs").isArray()) {
            var ids=JsonNodeFactory.instance.arrayNode();
            object.path("sourceRefs").forEach(value -> ids.add(value.isIntegralNumber()?JsonNodeFactory.instance.stringNode(value.asString()):value.deepCopy()));
            object.set("sourceRefs",ids);
        }
        object.properties().forEach(entry -> stringifyEvidenceReferences(entry.getValue()));
    }
    private static String error(FileParseDebugOutcome outcome) {
        return outcome.issues().stream().filter(FileParseDebugOutcome.Issue::blocking).map(FileParseDebugOutcome.Issue::code).findFirst().orElse(null);
    }
}
