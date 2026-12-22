package io.saasforge.im.adapter.json;

import io.saasforge.common.crypto.Sha256Digests;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.port.ImContentCodec;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

public final class JsonImContentCodec implements ImContentCodec {
    private final ObjectMapper json;

    public JsonImContentCodec(ObjectMapper json) {
        this.json = Objects.requireNonNull(json).rebuild()
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true).build();
    }

    @Override
    public String encode(ImContent content) {
        try {
            byte[] bytes = json.writeValueAsBytes(Objects.requireNonNull(content));
            ImRules.require(bytes.length <= 65536, "IM_PAYLOAD_TOO_LARGE");
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (tools.jackson.core.JacksonException failure) {
            throw new ImException("IM_PAYLOAD_ENCODING_FAILED");
        }
    }

    @Override
    public ImContent decode(String content) {
        ImRules.require(content != null && content.getBytes(StandardCharsets.UTF_8).length <= 100000,
                "IM_PAYLOAD_TOO_LARGE");
        try {
            ImContent decoded = json.readValue(content, ImContent.class);
            encode(decoded);
            return decoded;
        } catch (tools.jackson.core.JacksonException failure) {
            throw new ImException("IM_PAYLOAD_DECODING_FAILED");
        }
    }

    @Override
    public String fingerprint(Object request) {
        try {
            byte[] bytes = json.writeValueAsBytes(request);
            ImRules.require(bytes.length <= 70000, "IM_PAYLOAD_TOO_LARGE");
            return Sha256Digests.bytes(bytes);
        } catch (tools.jackson.core.JacksonException failure) {
            throw new ImException("IM_DIGEST_FAILED");
        }
    }
}
