package io.saasforge.ai.port;

import tools.jackson.databind.JsonNode;
import io.saasforge.ai.core.AiInvocationPayloadContext;
import io.saasforge.ai.core.AiPayloadDigest;
import io.saasforge.ai.core.AiStoredPayload;

public interface AiInvocationPayloadCodec {

    AiStoredPayload encode(AiInvocationPayloadContext context, JsonNode plaintext);

    AiPayloadDigest fingerprint(AiInvocationPayloadContext context, JsonNode plaintext);

    JsonNode decode(AiInvocationPayloadContext context, AiStoredPayload storedPayload);
}
