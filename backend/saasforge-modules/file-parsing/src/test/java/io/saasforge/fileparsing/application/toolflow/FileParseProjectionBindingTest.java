package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowValueResolver;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseValueBinding;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseProjectionBindingTest {
    private static final JsonMapper JSON = new JsonMapper();
    @Test void pureReplayResolvesNativeLexicalViewsWithoutInventingAnyDurableExecutionRecords() {
        var resolver = new FileParseFlowValueResolver();
        var view = new FileParseFlowValueResolver.Inputs() {
            public JsonNode stageInput() { return JSON.readTree("{\"title\":\"original\"}"); }
            public JsonNode nodeOutput(String id) { return id.equals("clean") ? JSON.readTree("{\"value\":\"cleaned\"}") : null; }
            public JsonNode item(String loop) { return loop == null ? JSON.readTree("{\"index\":2}") : JSON.readTree("{\"index\":1}"); }
        };
        for (var entry : Map.of(
                "{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/title\"}", "\"original\"",
                "{\"type\":\"REFERENCE\",\"from\":\"NODE_OUTPUT\",\"node\":\"clean\",\"pointer\":\"/value\"}", "\"cleaned\"",
                "{\"type\":\"REFERENCE\",\"from\":\"ITEM\",\"pointer\":\"/index\"}", "2",
                "{\"type\":\"REFERENCE\",\"from\":\"ITEM\",\"loop\":\"outer\",\"pointer\":\"/index\"}", "1").entrySet()) {
            var binding = binding(entry.getKey());
            assertThat(resolver.resolve(binding, "body/inputs/value", "node", view, (expression, slot, node, inputs) -> {
                throw new AssertionError("reference cannot evaluate expressions");
            })).isEqualTo(JSON.readTree(entry.getValue()));
        }
    }

    @Test void missingReferenceCannotTurnIntoNullOrAnImplicitFalse() {
        var resolver = new FileParseFlowValueResolver();
        var view = new FileParseFlowValueResolver.Inputs() {
            public JsonNode stageInput() { return JSON.readTree("{\"actualNull\":null}"); }
            public JsonNode nodeOutput(String id) { return null; }
            public JsonNode item(String loop) { return null; }
        };
        var missing = binding("{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/missing\"}");
        assertThatThrownBy(() -> resolver.resolve(missing, "body", "node", view, null)).hasMessageContaining("BINDING_MISSING");
        var actualNull = binding("{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/actualNull\"}");
        assertThat(resolver.resolve(actualNull, "body", "node", view, null).isNull()).isTrue();
    }
    private static FileParseValueBinding binding(String json) {
        return io.saasforge.common.json.JsonContractSupport.readContract(JSON.readTree(json), FileParseValueBinding.class);
    }
}
