package io.saasforge.fileparsing.core.transform;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseProjectionTransform;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.util.List;

/** Independent test oracle: no builtin engine is used to compute this result. */
public final class CustomMoneyTransform implements FileParseProjectionTransform {
    private final JsonMapper mapper = new JsonMapper();
    @Override public FileParseProjectionDescriptor descriptor() {
        return new FileParseProjectionDescriptor("custom.money", "1", "a".repeat(64), FileParseStageCode.MAP,
                mapper.readTree("{\"type\":\"object\",\"additionalProperties\":false}"), FileParseProjectionDescriptor.Limits.DEFAULT);
    }
    @Override public FileParseTransformEngine.Result execute(FileParseProjectionInput input) {
        var before = input.candidates().getFirst().value().path("raw");
        var amount = mapper.getNodeFactory().numberNode(new BigDecimal(before.asText()));
        return new FileParseTransformEngine.Result(mapper.createObjectNode().set("amount", amount), List.of(
                new FileParseTransformEngine.Trace("/raw", "/amount", "amount", "1", FileParseTransformEngine.Operation.MAP,
                        input.candidates().getFirst().sourceRefs(), before, amount)), List.of());
    }
}
