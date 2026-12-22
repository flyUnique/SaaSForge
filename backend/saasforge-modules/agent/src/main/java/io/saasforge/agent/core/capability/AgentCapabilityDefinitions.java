package io.saasforge.agent.core.capability;

import tools.jackson.databind.JsonNode;
import io.saasforge.common.json.JsonContractSupport;
import java.nio.charset.StandardCharsets;

public final class AgentCapabilityDefinitions {
    private AgentCapabilityDefinitions() { }
    public static JsonNode schema(JsonNode value) {
        if (value == null || !value.isObject() && !value.isBoolean()
                || JsonContractSupport.canonicalJson(value).getBytes(StandardCharsets.UTF_8).length > 131_072)
            throw new IllegalArgumentException("Invalid or oversized native capability schema");
        var result = JsonContractSupport.canonicalTree(value);
        rejectExternalReferences(result);
        com.networknt.schema.SchemaRegistry.withDialect(com.networknt.schema.dialect.Draft202012.getInstance()).getSchema(result);
        return result;
    }
    public static JsonNode configuration(JsonNode value) { return object(value, 16_384); }
    private static JsonNode object(JsonNode value, int budget) {
        if (value == null || !value.isObject() || JsonContractSupport.canonicalJson(value).getBytes(StandardCharsets.UTF_8).length > budget)
            throw new IllegalArgumentException("Invalid or oversized native capability JSON");
        return JsonContractSupport.canonicalTree(value);
    }
    private static void rejectExternalReferences(JsonNode value) {
        if (value.isObject()) {
            value.properties().forEach(entry -> {
                if (java.util.Set.of("$ref", "$dynamicRef", "$recursiveRef").contains(entry.getKey()) && (!entry.getValue().isTextual() || !entry.getValue().textValue().startsWith("#")))
                    throw new IllegalArgumentException("External capability schema reference forbidden");
                rejectExternalReferences(entry.getValue());
            });
        } else if (value.isArray()) value.forEach(AgentCapabilityDefinitions::rejectExternalReferences);
    }
}
