package io.saasforge.fileparsing.core.toolflow.definition;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

public record FileParseFlowDefinition(String schemaVersion, FileParseFlowNodeDefinition body) {
    public static final String VERSION = "file-parse-tool-flow/v1";
    public FileParseFlowDefinition {
        if (!VERSION.equals(schemaVersion)) throw new IllegalArgumentException("unsupported file parse flow contract");
        Objects.requireNonNull(body, "flow body");
        inspect(body, new HashSet<>(), 1, 0, FileParseFlowLimits.defaults());
    }
    public static FileParseFlowDefinition parse(String source) {
        if (source == null || source.length() > 262144 || source.getBytes(StandardCharsets.UTF_8).length > 262144)
            throw new IllegalArgumentException("flow definition exceeds byte budget");
        return parse(JsonContractSupport.strictMapper().readTree(source));
    }
    public static FileParseFlowDefinition parse(JsonNode source) {
        var bounded = FileParseFlowContracts.json(source, 262144);
        return JsonContractSupport.readContract(bounded, FileParseFlowDefinition.class);
    }
    public JsonNode toJson() {
        JsonNode value = JsonContractSupport.strictMapper().valueToTree(this);
        canonicalSets(body, value.path("body"));
        return FileParseFlowContracts.json(value, 262144);
    }
    public String digest() { return CanonicalJson.sha256Hex(toJson()); }
    private static void canonicalSets(FileParseFlowNodeDefinition node, JsonNode value) {
        switch (node) {
            case FileParseFlowNodeDefinition.Tool ignored -> { }
            case FileParseFlowNodeDefinition.Sequence sequence -> {
                for (int i = 0; i < sequence.steps().size(); i++) canonicalSets(sequence.steps().get(i), value.path("steps").get(i));
            }
            case FileParseFlowNodeDefinition.Switch choice -> {
                for (int i = 0; i < choice.cases().size(); i++) canonicalSets(choice.cases().get(i).body(), value.path("cases").get(i).path("body"));
                canonicalSets(choice.defaultBranch().body(), value.path("default").path("body"));
            }
            case FileParseFlowNodeDefinition.Parallel parallel -> {
                for (int i = 0; i < parallel.branches().size(); i++) canonicalSets(parallel.branches().get(i).body(), value.path("branches").get(i).path("body"));
            }
            case FileParseFlowNodeDefinition.Foreach foreach -> canonicalSets(foreach.body(), value.path("body"));
            case FileParseFlowNodeDefinition.Fallback fallback -> {
                ((tools.jackson.databind.node.ObjectNode) value.path("continueOn")).set("contentReasons",
                        JsonContractSupport.strictMapper().valueToTree(fallback.continueOn().contentReasons().stream().map(Enum::name).sorted().toList()));
                for (int i = 0; i < fallback.attempts().size(); i++) canonicalSets(fallback.attempts().get(i).body(), value.path("attempts").get(i).path("body"));
            }
        }
    }
    private static void inspect(FileParseFlowNodeDefinition node, Set<String> ids, int depth, int foreachDepth, FileParseFlowLimits limits) {
        if (!ids.add(node.id())) throw new IllegalArgumentException("duplicate static flow node id");
        if (depth > limits.maximumDepth() || ids.size() > limits.maximumStaticNodes()) throw new IllegalArgumentException("flow tree budget exceeded");
        int nested = foreachDepth + (node instanceof FileParseFlowNodeDefinition.Foreach ? 1 : 0);
        if (nested > limits.maximumForeachDepth()) throw new IllegalArgumentException("nested foreach budget exceeded");
        for (var child : node.children()) inspect(child, ids, depth + 1, nested, limits);
    }
}
