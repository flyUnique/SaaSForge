package io.saasforge.cache.adapter.metadata;

import io.saasforge.metadata.MetadataScope;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataResourceSchema;
import java.time.Duration;
import java.util.Set;

public final class CachePolicyMetadataSchema implements MetadataResourceSchema {
    private static final Set<String> FIELDS = Set.of("mode", "localTtlMs", "redisTtlMs", "negativeTtlMs", "maximumEntries", "maximumWeightBytes", "maximumEntryBytes", "allowSourceFallback");
    private final MetadataSnapshotCodec codec;
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
    public CachePolicyMetadataSchema(MetadataSnapshotCodec codec) { this.codec = codec; }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NATIVE_ALIAS, java.util.Set.of(MetadataScope.APP, MetadataScope.GLOBAL), "CACHE_POLICY_CURRENT_REVISION", false, false, "CACHE_CURRENT_REVISION_IS_NATIVE_AUTHORITY", null);
    }
    @Override public String resourceType() { return "CACHE_POLICY"; }
    @Override public boolean canRestore(int version) { return version == 1; }
    @Override public MetadataSnapshot encode(int version, String json) {
        if (!canRestore(version)) throw new IllegalArgumentException("Unsupported cache policy schema");
        MetadataSnapshot snapshot = codec.encode(version, json, FIELDS);
        parse(snapshot.canonicalJson());
        return snapshot;
    }
    public MetadataSnapshot snapshot(CachePolicy policy) {
        var node = mapper.createObjectNode(); node.put("mode", policy.mode().name());
        node.put("localTtlMs", policy.localTtl().toMillis()); node.put("redisTtlMs", policy.redisTtl().toMillis()); node.put("negativeTtlMs", policy.negativeTtl().toMillis());
        node.put("maximumEntries", policy.maximumEntries()); node.put("maximumWeightBytes", policy.maximumWeightBytes()); node.put("maximumEntryBytes", policy.maximumEntryBytes()); node.put("allowSourceFallback", policy.allowSourceFallback());
        return encode(1, node.toString());
    }
    public CachePolicy policy(MetadataSnapshot snapshot) {
        encode(snapshot.schemaVersion(), snapshot.canonicalJson()); return parse(snapshot.canonicalJson());
    }
    private CachePolicy parse(String json) {
        try {
            JsonNode node = mapper.readTree(json);
            if (node.size() != FIELDS.size() || !node.path("mode").isTextual() || !node.path("allowSourceFallback").isBoolean()) throw new IllegalArgumentException("Incomplete cache policy snapshot");
            return new CachePolicy(CacheMode.valueOf(node.get("mode").textValue()), Duration.ofMillis(number(node, "localTtlMs")), Duration.ofMillis(number(node, "redisTtlMs")), Duration.ofMillis(number(node, "negativeTtlMs")), Math.toIntExact(number(node, "maximumEntries")), number(node, "maximumWeightBytes"), Math.toIntExact(number(node, "maximumEntryBytes")), node.get("allowSourceFallback").booleanValue());
        } catch (tools.jackson.core.JacksonException ex) { throw new IllegalArgumentException("Invalid policy JSON", ex); }
    }
    private long number(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong()) throw new IllegalArgumentException("Invalid policy number: " + field);
        return value.longValue();
    }
}
