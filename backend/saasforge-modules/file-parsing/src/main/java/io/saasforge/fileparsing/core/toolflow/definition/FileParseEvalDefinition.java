package io.saasforge.fileparsing.core.toolflow.definition;

import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionDefinition;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

public record FileParseEvalDefinition(ExpressionDefinition definition, ExpectedResultType resultType,
        Map<String, FileParseValueBinding> inputs) implements FileParseValueBinding {
    public FileParseEvalDefinition {
        Objects.requireNonNull(definition, "expression definition");
        Objects.requireNonNull(resultType, "expression result type");
        FileParseFlowContracts.text(definition.providerCode(), "expression provider");
        FileParseFlowContracts.version(definition.providerContractVersion());
        FileParseFlowContracts.version(definition.dialectVersion());
        String source = io.saasforge.common.json.JsonValues.requireValidUtf16(
                Objects.requireNonNull(definition.source(), "expression source"), "expression source");
        if (source.isBlank()) throw new IllegalArgumentException("expression source must be explicit");
        if (source.length() > 4096 || source.getBytes(StandardCharsets.UTF_8).length > 4096)
            throw new IllegalArgumentException("expression source budget exceeded");
        inputs = Map.copyOf(Objects.requireNonNull(inputs, "expression bindings"));
        if (inputs.size() > 512 || inputs.values().stream().anyMatch(FileParseEvalDefinition.class::isInstance))
            throw new IllegalArgumentException("expression bindings must be bounded references or constants");
        for (String key : inputs.keySet()) FileParseFlowContracts.portName(key);
    }
}
