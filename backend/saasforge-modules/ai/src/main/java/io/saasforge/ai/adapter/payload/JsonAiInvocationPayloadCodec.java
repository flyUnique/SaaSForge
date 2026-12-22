package io.saasforge.ai.adapter.payload;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.core.AiInvocationPayloadContext;
import io.saasforge.ai.core.AiPayloadDigest;
import io.saasforge.ai.core.AiStoredPayload;
import io.saasforge.ai.port.AiInvocationPayloadCodec;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/** Direct JSON text storage with an exact-text digest. Repositories enforce App/tenant isolation. */
public final class JsonAiInvocationPayloadCodec implements AiInvocationPayloadCodec {

    private final ObjectMapper objectMapper;

    public JsonAiInvocationPayloadCodec(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public AiStoredPayload encode(AiInvocationPayloadContext context, JsonNode value) {
        Objects.requireNonNull(context, "context must not be null");
        String serialized = serialize(value);
        return new AiStoredPayload(serialized, fingerprint(serialized));
    }

    @Override
    public AiPayloadDigest fingerprint(AiInvocationPayloadContext context, JsonNode value) {
        Objects.requireNonNull(context, "context must not be null");
        return fingerprint(serialize(value));
    }

    @Override
    public JsonNode decode(AiInvocationPayloadContext context, AiStoredPayload storedPayload) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(storedPayload, "storedPayload must not be null");
        if (storedPayload.payload() == null) throw cannotRead();
        try {
            if (!MessageDigest.isEqual(hex(fingerprint(storedPayload.payload()).digest()),
                    hex(storedPayload.fingerprint().digest()))) throw cannotRead();
            JsonNode value = objectMapper.readTree(storedPayload.payload());
            if (value == null) throw cannotRead();
            return value;
        } catch (Exception invalid) {
            throw cannotRead();
        }
    }

    private static IllegalArgumentException cannotRead() {
        return new IllegalArgumentException("AI invocation payload is invalid or unavailable");
    }

    private AiPayloadDigest fingerprint(String serialized) {
        try {
            byte[] bytes = serialized.getBytes(StandardCharsets.UTF_8);
            return new AiPayloadDigest(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private String serialize(JsonNode value) {
        Objects.requireNonNull(value, "value must not be null");
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("AI invocation payload cannot be serialized");
        }
    }

    private static byte[] hex(String value) {
        return HexFormat.of().parseHex(value);
    }
}
