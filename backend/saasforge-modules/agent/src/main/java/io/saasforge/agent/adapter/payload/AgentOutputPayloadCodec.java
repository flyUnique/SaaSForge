package io.saasforge.agent.adapter.payload;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContext;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.payload.AgentPayloadCodec;

/** Direct event text plus its canonical digest; event queries enforce run scope and authorization. */
public final class AgentOutputPayloadCodec {
    private AgentOutputPayloadCodec() {}

    public static void encode(
            AgentPayloadCodec payloadCodec,
            AgentRuntimeScope scope,
            Long eventId,
            String text,
            ObjectNode eventPayload) {
        var value = tools.jackson.databind.node.StringNode.valueOf(text);
        var payload = payloadCodec.encode(context(scope, eventId), value);
        eventPayload.put("body", text);
        eventPayload.put("bodyDigest", payload.digest());
    }

    public static String decode(
            AgentPayloadCodec payloadCodec,
            AgentRuntimeScope scope,
            Long eventId,
            JsonNode node) {
        var payload = new AgentStoredPayload(node.path("body").toString(), node.path("bodyDigest").asText());
        return payloadCodec.decode(context(scope, eventId), payload).textValue();
    }

    private static AgentPayloadContext context(AgentRuntimeScope scope, Long id) {
        return new AgentPayloadContext(scope, "AGENT_OUTPUT_EVENT", id, "ANSWER_TEXT");
    }
}
