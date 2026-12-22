package io.saasforge.fileparsing.core.toolflow.plan;

import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionEvaluationReceipt;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;

import java.math.BigDecimal;
import java.util.Objects;

public record FileParseFlowExpressionResult(ExpectedResultType resultType, Object value,
        ExpressionEvaluationReceipt receipt, String bindingDigest, String inputDigest, String resultDigest) {
    public FileParseFlowExpressionResult {
        Objects.requireNonNull(resultType); Objects.requireNonNull(receipt);
        boolean valid = switch (resultType) {
            case BOOLEAN -> value instanceof Boolean;
            case NUMBER -> value instanceof BigDecimal;
            case STRING -> value instanceof String;
        };
        if (!valid || !"SUCCESS".equals(receipt.outcome())) throw new IllegalArgumentException("invalid expression result evidence");
        bindingDigest = FileParseFlowContracts.digest(bindingDigest); inputDigest = FileParseFlowContracts.digest(inputDigest);
        resultDigest = FileParseFlowContracts.digest(resultDigest);
        var bounded=FileParseFlowContracts.json(io.saasforge.common.json.JsonContractSupport.strictMapper().valueToTree(value),8192);
        if(receipt.durationMs()<0 || !resultDigest.equals(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(
                io.saasforge.common.json.JsonContractSupport.strictMapper().valueToTree(java.util.Map.of("type",resultType,"value",bounded)))))
            throw new IllegalArgumentException("expression result digest does not match its declared typed value");
    }
    /** JSONB normalizes 1.00 to 1; the explicit type tag owns reconstruction, never string/boolean coercion. */
    public static FileParseFlowExpressionResult parse(tools.jackson.databind.JsonNode source) {
        var wire=io.saasforge.common.json.JsonContractSupport.readContract(FileParseFlowContracts.json(source,262144),Wire.class);
        if(wire.resultType()==null || wire.value()==null)throw new IllegalArgumentException("missing expression result type/value");
        Object typed=switch(wire.resultType()) {
            case BOOLEAN -> { if(!wire.value().isBoolean())throw new IllegalArgumentException("invalid BOOLEAN result");yield wire.value().booleanValue(); }
            case NUMBER -> { if(!wire.value().isNumber())throw new IllegalArgumentException("invalid NUMBER result");yield wire.value().decimalValue(); }
            case STRING -> { if(!wire.value().isTextual())throw new IllegalArgumentException("invalid STRING result");yield wire.value().asString(); }
        };
        return new FileParseFlowExpressionResult(wire.resultType(),typed,wire.receipt(),wire.bindingDigest(),wire.inputDigest(),wire.resultDigest());
    }
    private record Wire(ExpectedResultType resultType,tools.jackson.databind.JsonNode value,ExpressionEvaluationReceipt receipt,
            String bindingDigest,String inputDigest,String resultDigest) { }

}
