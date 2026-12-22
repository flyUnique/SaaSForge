package io.saasforge.agent.adapter.payload;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.payload.AgentPayloadContext;
import io.saasforge.agent.core.payload.AgentPayloadException;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.payload.AgentPayloadCodec;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Objects;

/** Canonical JSON storage; trusted repositories enforce App, tenant and aggregate scope. */
public final class JsonAgentPayloadCodec implements AgentPayloadCodec {
    private final ObjectMapper json;
    private final int maximumPayloadBytes;

    public JsonAgentPayloadCodec(ObjectMapper json, int maximumPayloadBytes) {
        this.json = Objects.requireNonNull(json, "json must not be null");
        this.maximumPayloadBytes = AgentContracts.requirePositive(maximumPayloadBytes, "maximumPayloadBytes");
    }

    public JsonAgentPayloadCodec withPayloadLimit(int limit) {
        return new JsonAgentPayloadCodec(json, limit);
    }

    @Override
    public AgentStoredPayload encode(AgentPayloadContext context, JsonNode value) {
        Objects.requireNonNull(context, "context must not be null");
        byte[] bytes = canonicalPayload(value);
        return new AgentStoredPayload(new String(bytes, StandardCharsets.UTF_8), AgentCanonicalJson.sha256Hex(value));
    }

    @Override
    public AgentPayloadDigest fingerprint(AgentPayloadContext context, JsonNode value) {
        Objects.requireNonNull(context, "context must not be null");
        canonicalPayload(value);
        return new AgentPayloadDigest(AgentCanonicalJson.sha256Hex(value));
    }

    @Override
    public JsonNode decode(AgentPayloadContext context, AgentStoredPayload payload) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(payload, "payload must not be null");
        if (payload.isRedacted()) throw invalidPayload();
        try {
            if (payload.payload().getBytes(StandardCharsets.UTF_8).length > maximumPayloadBytes) throw invalidPayload();
            JsonNode value = json.readTree(payload.payload());
            canonicalPayload(value);
            if (!MessageDigest.isEqual(AgentCanonicalJson.sha256Hex(value).getBytes(StandardCharsets.US_ASCII),
                    payload.digest().getBytes(StandardCharsets.US_ASCII))) throw invalidPayload();
            return value;
        } catch (Exception invalid) {
            throw invalidPayload();
        }
    }

    private byte[] canonicalPayload(JsonNode value) {
        byte[] bytes = AgentCanonicalJson.canonicalBytes(Objects.requireNonNull(value, "value must not be null"));
        if (bytes.length > maximumPayloadBytes) {
            throw new AgentPayloadException("agent payload exceeds its configured limit");
        }
        return bytes;
    }

    private static AgentPayloadException invalidPayload() {
        return new AgentPayloadException("agent payload is invalid or unavailable");
    }
}
