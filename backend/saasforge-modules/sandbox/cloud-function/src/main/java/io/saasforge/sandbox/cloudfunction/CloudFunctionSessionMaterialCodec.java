package io.saasforge.sandbox.cloudfunction;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.sandbox.core.runtime.SandboxProtocolException;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxProviderSessionMaterial;

import java.util.Objects;

public final class CloudFunctionSessionMaterialCodec {

    public static final String FORMAT = "cloud-function-session-v2";

    private final ObjectMapper objectMapper;

    public CloudFunctionSessionMaterialCodec(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null").rebuild()
                .findAndAddModules()
                .disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
    }

    public SandboxProviderSessionMaterial encode(CloudFunctionSessionMaterial material) {
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(Objects.requireNonNull(material, "material must not be null"));
            return new SandboxProviderSessionMaterial(FORMAT, bytes, SandboxContentDigests.sha256(bytes), java.util.Set.of());
        } catch (JacksonException exception) {
            throw new IllegalStateException("Cannot encode cloud-function session material", exception);
        }
    }

    public CloudFunctionSessionMaterial decode(SandboxProviderSessionMaterial encoded) {
        Objects.requireNonNull(encoded, "encoded must not be null");
        if (!FORMAT.equals(encoded.format())) {
            throw new SandboxProtocolException("cloud-function session material format is invalid");
        }
        return encoded.use(bytes -> {
            if (!SandboxContentDigests.sha256(bytes).equals(encoded.digest())) {
                throw new SandboxProtocolException("cloud-function session material digest is invalid");
            }
            try {
                return objectMapper.readValue(bytes, CloudFunctionSessionMaterial.class);
            } catch (JacksonException exception) {
                throw new SandboxProtocolException("cloud-function session material payload is invalid");
            }
        });
    }
}
