package io.saasforge.app.cache.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyMutation;
import io.saasforge.cache.core.CachePolicyRecord;
import io.saasforge.cache.core.CachePolicyPublication;
import io.saasforge.metadata.MetadataScope;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

@Component
public final class CachePolicyWebMapper {
    public record PolicyValues(CacheMode mode, int localTtlSeconds, int redisTtlSeconds, int negativeTtlSeconds,
                               int maximumEntries, long maximumWeightBytes, int maximumEntryBytes, boolean allowSourceFallback) { }
    public record PolicyView(Long id, @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"GLOBAL", "APP"}) MetadataScope scope, Long appId, String sceneCode, PolicyValues policy, long versionNo,
                             Long createdBy, Instant createdAt, Long updatedBy, Instant updatedAt, Long draftRevisionId, Long publishedRevisionId) { }
    public record RestoreCommand(Long metadataRevisionId, long expectedVersion) { }
    public record PublishCommand(Long metadataRevisionId, String expectedContentRevision) { }
    public CachePolicyMutation mutation(MetadataScope scope, String scene, JsonNode body) {
        object(body, Set.of("expectedVersion", "policy"));
        JsonNode policy = body.path("policy");
        object(policy, Set.of("mode", "localTtlSeconds", "redisTtlSeconds", "negativeTtlSeconds", "maximumEntries", "maximumWeightBytes", "maximumEntryBytes", "allowSourceFallback"));
        if (!policy.path("mode").isTextual() || !policy.path("allowSourceFallback").isBoolean()) throw new IllegalArgumentException("Invalid cache mode or fallback");
        return new CachePolicyMutation(scope, scene, new CachePolicy(CacheMode.valueOf(policy.get("mode").textValue()),
                Duration.ofSeconds(integer(policy, "localTtlSeconds")), Duration.ofSeconds(integer(policy, "redisTtlSeconds")), Duration.ofSeconds(integer(policy, "negativeTtlSeconds")),
                integer(policy, "maximumEntries"), textLong(policy, "maximumWeightBytes", false), integer(policy, "maximumEntryBytes"), policy.get("allowSourceFallback").booleanValue()), textLong(body, "expectedVersion", true));
    }
    public RestoreCommand restore(JsonNode body) {
        object(body, Set.of("metadataRevisionId", "expectedVersion"));
        return new RestoreCommand(textLong(body, "metadataRevisionId", false), textLong(body, "expectedVersion", true));
    }
    public PublishCommand publish(JsonNode body) {
        object(body, Set.of("metadataRevisionId", "expectedContentRevision"));
        if (!body.path("expectedContentRevision").isTextual() || body.path("expectedContentRevision").textValue().isBlank()) {
            throw new IllegalArgumentException("Expected content revision is required");
        }
        return new PublishCommand(textLong(body, "metadataRevisionId", false), body.path("expectedContentRevision").textValue());
    }
    public PolicyView view(CachePolicyRecord row, CachePolicyPublication publication) {
        return new PolicyView(row.id(), row.scope().scope(), row.scope().appId(), row.sceneCode(),
                values(row.policy()),
                row.versionNo(), row.createdBy(), row.createdAt(), row.updatedBy(), row.updatedAt(), publication.draftRevisionId(), publication.publishedRevisionId());
    }
    public PolicyValues values(CachePolicy policy) {
        return new PolicyValues(policy.mode(), Math.toIntExact(policy.localTtl().toSeconds()), Math.toIntExact(policy.redisTtl().toSeconds()),
                Math.toIntExact(policy.negativeTtl().toSeconds()), policy.maximumEntries(), policy.maximumWeightBytes(), policy.maximumEntryBytes(), policy.allowSourceFallback());
    }
    private void object(JsonNode node, Set<String> fields) {
        if (!node.isObject() || node.size() != fields.size()) throw new IllegalArgumentException("Incomplete cache policy request");
        node.propertyNames().iterator().forEachRemaining(field -> { if (!fields.contains(field)) throw new IllegalArgumentException("Unknown cache policy field"); });
    }
    private long textLong(JsonNode node, String field, boolean zero) {
        var value = node.path(field);
        if (!value.isTextual() || !value.textValue().matches(zero ? "0|[1-9][0-9]*" : "[1-9][0-9]*")) throw new IllegalArgumentException("ID/version must be a decimal string: " + field);
        return Long.parseLong(value.textValue());
    }
    private int integer(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToInt()) throw new IllegalArgumentException("Invalid cache integer: " + field);
        return value.intValue();
    }
}
