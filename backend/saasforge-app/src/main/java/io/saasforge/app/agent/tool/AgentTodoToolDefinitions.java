package io.saasforge.app.agent.tool;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityDefinition;

final class AgentTodoToolDefinitions {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private AgentTodoToolDefinitions() { }

    static LocalTrustedCapabilityDefinition openList(String code, String deploymentManifestDigest) {
        return definition(code, deploymentManifestDigest, """
                {"type":"object","additionalProperties":false,"properties":{"limit":{"type":"integer","minimum":1,"maximum":50}}}
                """, """
                {"type":"object","required":["status","count","returnedCount","items"],"additionalProperties":false,
                 "properties":{"status":{"type":"string"},"count":{"type":"integer"},"returnedCount":{"type":"integer"},
                 "items":{"type":"array","items":{"type":"object","required":["id","title","summary","priority","assigneeType","bizType","bizId","openedAt","read"],
                  "additionalProperties":false,"properties":{"id":{"type":"string"},"title":{"type":"string"},"summary":{"type":["string","null"]},
                  "priority":{"type":"string"},"assigneeType":{"type":"string"},"bizType":{"type":["string","null"]},"bizId":{"type":["string","null"]},
                  "openedAt":{"type":"string","format":"date-time"},"read":{"type":"boolean"}}}}}}
                """);
    }
    static LocalTrustedCapabilityDefinition followUp(String code, String deploymentManifestDigest) {
        return definition(code, deploymentManifestDigest, """
                {"type":"object","required":["title"],"additionalProperties":false,
                 "properties":{"title":{"type":"string","minLength":1},"summary":{"type":["string","null"]},"bizId":{"type":["string","null"]}}}
                """, """
                {"type":"object","required":["id","status","title","summary","assigneeType","bizType","bizId"],"additionalProperties":false,
                 "properties":{"id":{"type":"string"},"status":{"type":"string"},"title":{"type":"string"},"summary":{"type":["string","null"]},
                 "assigneeType":{"type":"string"},"bizType":{"type":["string","null"]},"bizId":{"type":["string","null"]}}}
                """);
    }
    private static LocalTrustedCapabilityDefinition definition(String code, String deploymentManifestDigest, String input, String output) {
        try { return new LocalTrustedCapabilityDefinition(code, JSON.readTree(input), JSON.readTree(output), deploymentManifestDigest); }
        catch (JacksonException exception) { throw new IllegalStateException("invalid native todo tool contract", exception); }
    }
}
