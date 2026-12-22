package io.saasforge.app.mcp;

import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.SecurityContext;
import io.modelcontextprotocol.spec.McpSchema;

import java.util.List;
import java.util.Map;
import java.util.Set;

final class SaaSForgeAddMcpTool implements McpTool {
    static final String NAME = "saasforge_add";
    private static final Map<String, Object> OPERAND = Map.of("type", "integer", "minimum", -1_000_000,
            "maximum", 1_000_000);
    private static final McpSchema.Tool DESCRIPTOR = McpSchema.Tool.builder(NAME, Map.of(
                    "type", "object", "properties", Map.of("a", OPERAND, "b", OPERAND),
                    "required", List.of("a", "b"), "additionalProperties", false))
            .description("Add two integers between -1000000 and 1000000. Does not access business data.")
            .outputSchema(Map.of("type", "object", "properties", Map.of("sum", Map.of("type", "integer")),
                    "required", List.of("sum"), "additionalProperties", false))
            .annotations(McpSchema.ToolAnnotations.builder().readOnlyHint(true).destructiveHint(false)
                    .idempotentHint(true).openWorldHint(false).build())
            .build();

    @Override
    public McpSchema.Tool descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public Access access() {
        return new Access("mcp:tool:add", "mcp:tool", null,
                Set.of(AuthenticationMethod.BEARER, AuthenticationMethod.API_KEY));
    }

    @Override
    public Map<String, Object> execute(SecurityContext caller, Map<String, Object> arguments) {
        return Map.of("sum", ((Number) arguments.get("a")).intValue() + ((Number) arguments.get("b")).intValue());
    }
}
