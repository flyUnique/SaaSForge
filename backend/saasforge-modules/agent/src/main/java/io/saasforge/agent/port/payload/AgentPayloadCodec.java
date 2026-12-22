package io.saasforge.agent.port.payload;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContext;

public interface AgentPayloadCodec {

    AgentStoredPayload encode(AgentPayloadContext context, JsonNode plaintext);

    AgentPayloadDigest fingerprint(AgentPayloadContext context, JsonNode plaintext);

    JsonNode decode(AgentPayloadContext context, AgentStoredPayload storedPayload);
}
