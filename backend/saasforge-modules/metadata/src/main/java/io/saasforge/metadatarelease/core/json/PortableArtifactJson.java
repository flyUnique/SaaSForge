package io.saasforge.metadatarelease.core.json;

import io.saasforge.metadata.json.NativeMetadataRevisionJsonModule;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.PortableArtifactCollections;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class PortableArtifactJson {

    private final ObjectMapper mapper;

    public PortableArtifactJson() {
        mapper = JsonMapper.builder()
                .addModule(new NativeMetadataRevisionJsonModule())
                .disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .build();
    }

    public String digest(String json) {
        return HexFormat.of().formatHex(sha256(canonicalBytes(json)));
    }

    public byte[] sha256(byte[] value) {
        return io.saasforge.common.crypto.Sha256Digests.rawBytes(value);
    }

    public byte[] canonicalJsonArray(String... values) {
        Objects.requireNonNull(values, "values must not be null");
        var array = JsonNodeFactory.instance.arrayNode();
        for (String value : values) {
            array.add(readCanonicalTree(value));
        }
        return writeCanonical(array).getBytes(StandardCharsets.UTF_8);
    }

    public byte[] canonicalBytes(String json) {
        return writeCanonical(readCanonicalTree(json)).getBytes(StandardCharsets.UTF_8);
    }

    public String canonicalize(String json) {
        return writeCanonical(readCanonicalTree(json));
    }

    public String canonicalJson(Object value) {
        Objects.requireNonNull(value, "value must not be null");
        return writeCanonical(normalize(mapper.valueToTree(value)));
    }

    public String digestValue(Object value) {
        return HexFormat.of().formatHex(sha256(canonicalJson(value).getBytes(StandardCharsets.UTF_8)));
    }

    public String artifactDigest(
            ArtifactKey key,
            String originDomain,
            String version,
            int schemaVersion,
            String payloadJson,
            List<ArtifactRef> dependencies,
            List<EnvironmentRequirement> environmentRequirements,
            List<CapabilityRequirement> capabilities,
            List<PortableAttachment> attachments
    ) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("key", key);
        content.put("originDomain", originDomain);
        content.put("version", version);
        content.put("schemaVersion", schemaVersion);
        content.put("payload", readCanonicalTree(payloadJson));
        content.put("dependencies", PortableArtifactCollections.dependencies(dependencies));
        content.put("environmentRequirements", PortableArtifactCollections.requirements(environmentRequirements));
        content.put("capabilities", PortableArtifactCollections.capabilities(capabilities));
        content.put("attachments", PortableArtifactCollections.attachments(attachments));
        return digestValue(content);
    }

    private JsonNode readCanonicalTree(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("RELEASE_JSON_INVALID");
        }
        try {
            JsonNode node = mapper.readTree(value);
            if (node == null) {
                throw new IllegalArgumentException("RELEASE_JSON_INVALID");
            }
            return normalize(node);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("RELEASE_JSON_INVALID", exception);
        }
    }

    private String writeCanonical(JsonNode node) {
        return io.saasforge.common.json.JsonContractSupport.canonicalJson(normalize(node));
    }

    private JsonNode normalize(JsonNode node) {
        if (node.isObject()) {
            var result = JsonNodeFactory.instance.objectNode();
            node.properties().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> result.set(entry.getKey(), normalize(entry.getValue())));
            return result;
        }
        if (node.isArray()) {
            var result = JsonNodeFactory.instance.arrayNode();
            node.forEach(item -> result.add(normalize(item)));
            return result;
        }
        if (node.isFloatingPointNumber()) {
            BigDecimal value = node.decimalValue();
            BigDecimal normalized = value.signum() == 0 ? BigDecimal.ZERO : value.stripTrailingZeros();
            return JsonNodeFactory.instance.numberNode(normalized);
        }
        return node;
    }
}
