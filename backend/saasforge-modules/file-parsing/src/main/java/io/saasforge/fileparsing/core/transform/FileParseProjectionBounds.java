package io.saasforge.fileparsing.core.transform;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/** Candidate depth is independent of at most eight fixed saasforge envelope levels; all nodes/bytes count. */
public final class FileParseProjectionBounds {
    private static final int SAASFORGE_DEPTH = 8;
    private FileParseProjectionBounds() { }

    public static void requireContent(JsonNode value, FileParseProjectionDescriptor.Limits limits) {
        require(value, limits.maximumDepth(), limits);
    }
    public static void requireEnvelope(JsonNode value, FileParseProjectionDescriptor.Limits limits) {
        require(value, limits.maximumDepth() + SAASFORGE_DEPTH, limits);
    }
    public static void requireInput(FileParseProjectionInput input, FileParseProjectionDescriptor.Limits limits, ObjectMapper mapper) {
        input.candidates().forEach(candidate -> requireContent(candidate.value(), limits));
        requireContent(input.parameters(), limits);
        requireEnvelope(mapper.valueToTree(input), limits);
    }
    public static void requireResult(FileParseTransformEngine.Result result, FileParseProjectionDescriptor.Limits limits, ObjectMapper mapper) {
        if (result.transformations().size() > limits.maximumTraces() || result.problems().size() > limits.maximumProblems())
            throw new IllegalArgumentException("pure transform evidence budget exceeded");
        requireContent(result.value(), limits);
        result.transformations().forEach(trace -> {
            requireContent(trace.before(), limits);
            requireContent(trace.after(), limits);
        });
        requireEnvelope(mapper.valueToTree(result), limits);
    }
    public static void requireExecutions(JsonNode facts, ObjectMapper mapper) {
        var limits = FileParseProjectionDescriptor.Limits.DEFAULT;
        if (!facts.isArray() || facts.size() > 10000) throw new IllegalArgumentException("transform execution evidence budget exceeded");
        requireEnvelope(facts, limits);
        for (var fact : facts) {
            var input = mapper.convertValue(fact.path("input"), FileParseProjectionInput.class);
            requireInput(input, limits, mapper);
        }
    }
    private static void require(JsonNode value, int depth, FileParseProjectionDescriptor.Limits limits) {
        QualityJsonBounds.requireBounded(value, depth, limits.maximumNodes(), limits.maximumBytes());
        if (CanonicalJson.toCanonicalBytes(value).length > limits.maximumBytes()) throw new IllegalArgumentException("pure transform byte budget exceeded");
    }

    /** Accounts for normalized children before appending them, preventing source-reference amplification. */
    public static final class ResultBudget {
        private final QualityJsonBounds.Budget nodes;
        private final ObjectMapper mapper;
        private final long maximumBytes;
        private long bytes;
        private int traces;
        private int problems;
        public ResultBudget(JsonNode value, FileParseProjectionDescriptor.Limits limits, ObjectMapper mapper) {
            this.mapper = mapper;
            this.maximumBytes = limits.maximumBytes();
            this.nodes = new QualityJsonBounds.Budget(limits.maximumDepth() + SAASFORGE_DEPTH, limits.maximumNodes(), limits.maximumBytes());
            var skeleton = mapper.valueToTree(new FileParseTransformEngine.Result(value, List.of(), List.of()));
            nodes.add(skeleton, 0);
            bytes = CanonicalJson.toCanonicalBytes(skeleton).length;
            requireBytes();
        }
        public void trace(FileParseTransformEngine.Trace value) { add(mapper.valueToTree(value), traces++ > 0); }
        public void problem(FileParseTransformEngine.Problem value) { add(mapper.valueToTree(value), problems++ > 0); }
        private void add(JsonNode value, boolean separator) {
            nodes.add(value, 2);
            bytes += CanonicalJson.toCanonicalBytes(value).length + (separator ? 1 : 0);
            requireBytes();
        }
        private void requireBytes() {
            if (bytes > maximumBytes) throw new IllegalArgumentException("pure transform byte budget exceeded");
        }
    }
}
