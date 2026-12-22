package io.saasforge.fileparsing.core.payload;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;

import java.util.Objects;

/** Serializes durable processor and candidate payloads as direct, canonical JSON. */
public final class FileParsePayloadJsonCodec {
    private final ObjectReader reader;

    public FileParsePayloadJsonCodec(ObjectMapper mapper) {
        reader = Objects.requireNonNull(mapper, "mapper must not be null")
                .readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    public String encode(JsonNode payload) {
        return CanonicalJson.toCanonicalString(Objects.requireNonNull(payload, "payload must not be null"));
    }

    public JsonNode decode(String payload) {
        if (payload == null || payload.isBlank()) {
            throw new IllegalArgumentException("file parse payload must not be blank");
        }
        try {
            JsonNode result = reader.readTree(payload);
            if (result == null) {
                throw new IllegalArgumentException("file parse payload must contain JSON");
            }
            return result;
        } catch (JacksonException invalid) {
            throw new IllegalArgumentException("file parse payload is invalid JSON");
        }
    }
}
