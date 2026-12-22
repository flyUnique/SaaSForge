package io.saasforge.metadatachange.core;

import io.saasforge.common.crypto.Sha256Digests;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamWriteConstraints;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.ToStringSerializer;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.metadatachange.port.MetadataSnapshotCache;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

/** JSON boundary only: snapshots never contain executable Java type information. */
public final class MetadataSnapshotCodec {
    public static final int DEFAULT_MAXIMUM_BYTES = 256 * 1024;
    public static final int MAXIMUM_PROJECTION_BYTES = 2 * 1024 * 1024;
    private final int maximumBytes;
    private final MetadataSnapshotCache cache;

    public MetadataSnapshotCodec() { this(DEFAULT_MAXIMUM_BYTES); }

    /** Only trusted resource adapters may select a larger display projection budget. */
    public MetadataSnapshotCodec(int maximumBytes) {
        this(maximumBytes, MetadataSnapshotCache.direct());
    }

    public MetadataSnapshotCodec(int maximumBytes, MetadataSnapshotCache cache) {
        requireValidLimit(maximumBytes);
        this.maximumBytes = maximumBytes;
        this.cache = java.util.Objects.requireNonNull(cache, "cache");
    }
    private final ObjectMapper mapper = tools.jackson.databind.json.JsonMapper.builder(
                    tools.jackson.core.json.JsonFactory.builder()
                            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(128).build()).build())
            .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private final ObjectMapper projectionMapper = tools.jackson.databind.json.JsonMapper.builder(
                    tools.jackson.core.json.JsonFactory.builder()
                            .streamWriteConstraints(StreamWriteConstraints.builder().maxNestingDepth(128).build()).build())
            .disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            .addModule(new SimpleModule()
                    .addSerializer(Long.class, ToStringSerializer.instance)
                    .addSerializer(Long.TYPE, ToStringSerializer.instance)).build();

    /** Explicit display fields only; callers must select content and exclude secrets and runtime aggregates. */
    public MetadataSnapshot project(int version, Map<String, ?> fields) {
        if (fields == null || fields.keySet().stream().anyMatch(field -> field == null || field.isBlank())) {
            throw new IllegalArgumentException("Explicit snapshot fields required");
        }
        return encode(version, serialize(fields), fields.keySet());
    }

    /** Cache only the explicitly selected projection after the owning adapter has verified its native facts. */
    public MetadataSnapshot project(MetadataContentReference reference, Map<String, ?> fields) {
        return cached(reference, () -> project(reference.schemaVersion(), fields));
    }

    public MetadataSnapshot encode(MetadataContentReference reference, Supplier<String> json, Set<String> allowedFields) {
        return cached(reference, () -> encode(reference.schemaVersion(), json.get(), allowedFields));
    }

    private MetadataSnapshot cached(MetadataContentReference reference, Supplier<MetadataSnapshot> loader) {
        var snapshot = java.util.Objects.requireNonNull(cache.load(reference, loader), "snapshot");
        checkSize(snapshot.canonicalJson());
        reference.requireMatches(snapshot);
        return snapshot;
    }

    /** Resource-declared typed content, with nested Long values serialized as strings. */
    public JsonNode contentValue(Object content) {
        return parse(serialize(content));
    }

    /** Resource-declared JSON content. Numeric IDs in raw JSON remain the resource's contract. */
    public JsonNode jsonValue(String json) {
        return canonical(parse(json));
    }

    private String serialize(Object value) {
        try {
            String json = projectionMapper.writeValueAsString(value);
            checkSize(json);
            return json;
        } catch (JacksonException failure) {
            throw new IllegalArgumentException("Invalid snapshot projection", failure);
        }
    }

    public MetadataSnapshot encode(int version, String json, Set<String> allowedFields) {
        JsonNode root = parse(json);
        if (!root.isObject()) throw new IllegalArgumentException("Snapshot must be an object");
        root.propertyNames().iterator().forEachRemaining(field -> {
            if (!allowedFields.contains(field)) throw new IllegalArgumentException("Unknown snapshot field: " + field);
        });
        String canonical = canonical(root).toString();
        checkSize(canonical);
        return new MetadataSnapshot(version, canonical, digest(version, canonical));
    }

    /** Shared snapshot hash; callers own canonicalization and their resource's bounded content policy. */
    public static String digest(int schemaVersion, String canonicalJson) {
        if (schemaVersion < 1 || canonicalJson == null) throw new IllegalArgumentException("Invalid snapshot digest input");
        return Sha256Digests.bytes((schemaVersion + "\n" + canonicalJson).getBytes(StandardCharsets.UTF_8));
    }

    public MetadataSnapshotCodec withMaximumBytes(int bytes) {
        return bytes == maximumBytes ? this : new MetadataSnapshotCodec(bytes, cache);
    }

    public List<MetadataComparison.Difference> differences(String left, String right) {
        List<MetadataComparison.Difference> result = new ArrayList<>();
        compare("", left == null ? null : parse(left), right == null ? null : parse(right), result);
        return List.copyOf(result);
    }

    private void compare(String path, JsonNode left, JsonNode right, List<MetadataComparison.Difference> changes) {
        if (java.util.Objects.equals(left, right)) return;
        if (left != null && right != null && left.isObject() && right.isObject()) {
            Set<String> fields = new TreeSet<>();
            left.propertyNames().iterator().forEachRemaining(fields::add);
            right.propertyNames().iterator().forEachRemaining(fields::add);
            for (String field : fields) {
                compare(path + "/" + field.replace("~", "~0").replace("/", "~1"), left.get(field), right.get(field), changes);
            }
        } else {
            changes.add(new MetadataComparison.Difference(path, left == null ? null : left.toString(),
                    right == null ? null : right.toString()));
        }
    }

    private JsonNode parse(String json) {
        checkSize(json);
        try { return mapper.readTree(json); }
        catch (JacksonException ex) { throw new IllegalArgumentException("Invalid snapshot JSON", ex); }
    }
    private void checkSize(String json) {
        requireSize(json, maximumBytes);
    }
    public static void requireSize(String json, int maximumBytes) {
        requireValidLimit(maximumBytes);
        if (json == null || json.isBlank() || json.getBytes(StandardCharsets.UTF_8).length > maximumBytes) {
            throw new IllegalArgumentException("Snapshot must contain at most " + maximumBytes + " bytes");
        }
    }
    private static void requireValidLimit(int maximumBytes) {
        if (maximumBytes < 1 || maximumBytes > MAXIMUM_PROJECTION_BYTES) {
            throw new IllegalArgumentException("Snapshot budget must be between 1 and " + MAXIMUM_PROJECTION_BYTES + " bytes");
        }
    }
    private JsonNode canonical(JsonNode value) {
        if (value.isObject()) {
            ObjectNode result = mapper.createObjectNode();
            Set<String> fields = new TreeSet<>();
            value.propertyNames().iterator().forEachRemaining(fields::add);
            fields.forEach(field -> result.set(field, canonical(value.get(field))));
            return result;
        }
        if (value.isArray()) {
            ArrayNode result = mapper.createArrayNode();
            value.forEach(item -> result.add(canonical(item)));
            return result;
        }
        return value;
    }
}
