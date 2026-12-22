package io.saasforge.common.json;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;

/** Lossless JSON-valued field within a surrounding DTO; surrounding fields belong to the outer parser. */
public final class StrictJsonNodeDeserializer extends ValueDeserializer<JsonNode> {
    @Override public JsonNode deserialize(JsonParser parser, DeserializationContext context) {
        return JsonContractSupport.strictMapper().readerFor(JsonNode.class)
                .without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readValue(parser);
    }
}
