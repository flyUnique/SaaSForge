package io.saasforge.fileparsing.core.toolflow.definition;

import io.saasforge.common.json.JsonContractSupport;
import tools.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;

/** Shared lexical value semantics for durable execution and pure replay; contains no execution identities or ports. */
public final class FileParseFlowValueResolver {
    public interface Inputs {
        JsonNode stageInput();
        JsonNode nodeOutput(String id);
        JsonNode item(String loop);
    }
    @FunctionalInterface
    public interface Evaluations {
        JsonNode evaluate(FileParseEvalDefinition expression, String slot, String nodeKey, Map<String, Object> inputs);
    }
    public JsonNode resolve(FileParseValueBinding binding, String slot, String nodeKey, Inputs inputs, Evaluations evaluations) {
        if (binding instanceof FileParseValueBinding.Constant constant) return constant.value();
        if (binding instanceof FileParseEvalDefinition expression) {
            var values = new LinkedHashMap<String, Object>();
            boolean pending = false;
            for (var entry : expression.inputs().entrySet()) {
                var value = resolve(entry.getValue(), slot + "/inputs/" + entry.getKey(), nodeKey, inputs, evaluations);
                if (value == null) pending = true;
                else values.put(entry.getKey(), JsonContractSupport.strictMapper().convertValue(value, Object.class));
            }
            if (pending) return null;
            if (evaluations == null) throw new IllegalArgumentException("FLOW_EXPRESSION_EVALUATOR_REQUIRED");
            return evaluations.evaluate(expression, slot, nodeKey, values);
        }
        var reference = (FileParseValueBinding.Reference) binding;
        JsonNode root = switch (reference.from()) {
            case STAGE_INPUT -> inputs.stageInput();
            case NODE_OUTPUT -> inputs.nodeOutput(reference.node());
            case ITEM -> inputs.item(reference.loop());
        };
        if (root == null) throw new IllegalArgumentException(reference.from() == FileParseValueBinding.From.ITEM
                ? "FLOW_ITEM_SCOPE_INVALID" : "FLOW_BINDING_SOURCE_MISSING");
        var value = root.at(reference.pointer());
        if (value.isMissingNode()) {
            if (Boolean.TRUE.equals(reference.optional())) return reference.defaultValue();
            throw new IllegalArgumentException("FLOW_BINDING_MISSING");
        }
        return value.deepCopy();
    }
}
