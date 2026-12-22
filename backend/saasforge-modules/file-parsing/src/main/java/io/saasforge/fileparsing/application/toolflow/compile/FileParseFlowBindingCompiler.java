package io.saasforge.fileparsing.application.toolflow.compile;

import io.saasforge.fileparsing.core.toolflow.definition.FileParseEvalDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseValueBinding;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;

import java.util.Map;

public final class FileParseFlowBindingCompiler {
    public FileParseFlowPortSchema reference(FileParseValueBinding.Reference reference, FileParseFlowPortSchema stageInput,
            Map<String, FileParseFlowPortSchema> completed, Map<String, FileParseFlowPortSchema> loops) {
        FileParseFlowPortSchema source = switch (reference.from()) {
            case STAGE_INPUT -> stageInput;
            case NODE_OUTPUT -> completed.get(reference.node());
            case ITEM -> reference.loop() == null ? loops.values().stream().reduce((left, right) -> right).orElse(null) : loops.get(reference.loop());
        };
        if (source == null) throw new IllegalArgumentException("flow reference is not lexically reachable");
        var resolved = source.at(reference.pointer());
        if (!resolved.required() && !Boolean.TRUE.equals(reference.optional())) throw new IllegalArgumentException("possibly missing reference requires an explicit optional default");
        if (reference.defaultValue() != null) {
            if (resolved.schema().trusted()) throw new IllegalArgumentException("authorized sources cannot have fabricated defaults");
            resolved.schema().validateValue(reference.defaultValue());
        }
        return resolved.schema();
    }

    public FileParseFlowPortSchema literal(FileParseValueBinding binding) {
        if (binding instanceof FileParseValueBinding.Constant constant) return FileParseFlowPortSchema.constant(constant.value());
        if (binding instanceof FileParseEvalDefinition eval) return FileParseFlowPortSchema.scalar(switch (eval.resultType()) {
            case BOOLEAN -> "boolean";
            case NUMBER -> "number";
            case STRING -> "string";
        });
        throw new IllegalArgumentException("reference requires its lexical context");
    }
}
