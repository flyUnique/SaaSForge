package io.saasforge.agent.adapter.persistence.mybatis.metadata;


import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillCapabilityDependency;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.skill.AgentSkillDefinitionStatus;
import io.saasforge.agent.core.skill.AgentSkillDependency;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

public final class AgentSkillEntityConverter {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    public AgentSkillDefinitionEntity toDefinitionEntity(AgentSkillDefinition definition) {
        AgentSkillDefinition aggregate = Objects.requireNonNull(definition, "definition must not be null");
        AgentSkillDefinitionEntity entity = new AgentSkillDefinitionEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.skillCode = aggregate.code();
        entity.skillName = aggregate.name();
        entity.description = aggregate.description();
        entity.status = aggregate.status().name();
        entity.lastReleaseNo = aggregate.lastReleaseNo();
        entity.createdByType = aggregate.createdByType().name();
        entity.createdById = aggregate.createdById();
        entity.updatedByType = aggregate.updatedByType() == null ? null : aggregate.updatedByType().name();
        entity.updatedById = aggregate.updatedById();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = lastActionAt(aggregate.createdAt(), aggregate.updatedAt());
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public AgentSkillDefinition toDefinition(AgentSkillDefinitionEntity entity) {
        AgentSkillDefinitionEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentSkillDefinition(
                row.id,
                scope(row.appId, row.tenantId),
                row.skillCode,
                row.skillName,
                row.description,
                AgentSkillDefinitionStatus.valueOf(row.status),
                row.lastReleaseNo,
                PrincipalType.valueOf(row.createdByType),
                row.createdById,
                row.createdAt,
                row.updatedByType == null ? null : PrincipalType.valueOf(row.updatedByType),
                row.updatedById,
                row.updatedAt,
                row.versionNo
        );
    }

    public AgentSkillReleaseEntity toReleaseEntity(AgentSkillRelease release) {
        AgentSkillRelease aggregate = Objects.requireNonNull(release, "release must not be null");
        AgentSkillReleaseEntity entity = new AgentSkillReleaseEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.definitionId = aggregate.definitionId();
        entity.releaseNo = aggregate.releaseNo();
        entity.idempotencyKey = aggregate.idempotencyKey();
        entity.requestHash = aggregate.requestHash();
        entity.status = aggregate.status().name();
        entity.contentPayload = skillContentJson(aggregate.content());
        entity.contentHash = aggregate.contentHash();
        entity.validatedAt = aggregate.createdAt();
        entity.createdByType = aggregate.createdByType().name();
        entity.createdById = aggregate.createdById();
        entity.publishedByType = aggregate.publishedByType() == null ? null : aggregate.publishedByType().name();
        entity.publishedById = aggregate.publishedById();
        entity.publishedAt = aggregate.publishedAt();
        entity.retiredByType = aggregate.retiredByType() == null ? null : aggregate.retiredByType().name();
        entity.retiredById = aggregate.retiredById();
        entity.retiredAt = aggregate.retiredAt();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = lastActionAt(aggregate.createdAt(), aggregate.publishedAt(), aggregate.retiredAt());
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public List<AgentSkillReleaseSkillEntity> toReleaseSkillDependencyEntities(
            Long firstId,
            MetadataOwner scope,
            Long releaseId,
            List<AgentSkillDependency> dependencies,
            Instant now
    ) {
        Objects.requireNonNull(dependencies, "dependencies must not be null");
        List<AgentSkillDependency> sorted = dependencies.stream()
                .sorted(Comparator.comparing(AgentSkillDependency::skillReleaseId))
                .toList();
        return IntStream.range(0, sorted.size())
                .mapToObj(index -> toReleaseSkillDependencyEntity(
                        firstId + index,
                        scope,
                        releaseId,
                        sorted.get(index),
                        index,
                        now
                ))
                .toList();
    }

    public List<AgentSkillReleaseCapabilityEntity> toReleaseCapabilityDependencyEntities(
            Long firstId,
            MetadataOwner scope,
            Long releaseId,
            List<AgentSkillCapabilityDependency> dependencies,
            Instant now
    ) {
        Objects.requireNonNull(dependencies, "dependencies must not be null");
        List<AgentSkillCapabilityDependency> sorted = dependencies.stream()
                .sorted(Comparator.comparing(AgentSkillCapabilityDependency::capabilityVersionId))
                .toList();
        return IntStream.range(0, sorted.size())
                .mapToObj(index -> toReleaseCapabilityDependencyEntity(
                        firstId + index,
                        scope,
                        releaseId,
                        sorted.get(index),
                        index,
                        now
                ))
                .toList();
    }

    public AgentSkillReleaseSkillEntity toReleaseSkillDependencyEntity(
            Long id,
            MetadataOwner scope,
            Long releaseId,
            AgentSkillDependency dependency,
            int sortNo,
            Instant now
    ) {
        AgentSkillDependency aggregate = Objects.requireNonNull(dependency, "dependency must not be null");
        AgentSkillReleaseSkillEntity entity = new AgentSkillReleaseSkillEntity();
        entity.id = requirePositive(id, "id");
        applyScope(entity, Objects.requireNonNull(scope, "scope must not be null"));
        entity.skillReleaseId = requirePositive(releaseId, "releaseId");
        entity.dependencyReleaseId = aggregate.skillReleaseId();
        entity.dependencySkillCode = aggregate.skillRef().skillCode();
        entity.dependencyReleaseNo = aggregate.skillRef().releaseNo();
        entity.sortNo = requireNonNegative(sortNo, "sortNo");
        entity.createdAt = Objects.requireNonNull(now, "now must not be null");
        entity.updatedAt = now;
        return entity;
    }

    public AgentSkillReleaseCapabilityEntity toReleaseCapabilityDependencyEntity(
            Long id,
            MetadataOwner scope,
            Long releaseId,
            AgentSkillCapabilityDependency dependency,
            int sortNo,
            Instant now
    ) {
        AgentSkillCapabilityDependency aggregate = Objects.requireNonNull(dependency, "dependency must not be null");
        AgentSkillReleaseCapabilityEntity entity = new AgentSkillReleaseCapabilityEntity();
        entity.id = requirePositive(id, "id");
        applyScope(entity, Objects.requireNonNull(scope, "scope must not be null"));
        entity.skillReleaseId = requirePositive(releaseId, "releaseId");
        entity.capabilityVersionId = aggregate.capabilityVersionId();
        entity.capabilityCode = aggregate.capabilityRef().capabilityCode();
        entity.capabilityVersion = aggregate.capabilityRef().capabilityVersion();
        entity.sortNo = requireNonNegative(sortNo, "sortNo");
        entity.createdAt = Objects.requireNonNull(now, "now must not be null");
        entity.updatedAt = now;
        return entity;
    }

    public AgentSkillRelease toRelease(
            AgentSkillReleaseEntity entity,
            List<AgentSkillReleaseSkillEntity> skillDependencyEntities,
            List<AgentSkillReleaseCapabilityEntity> capabilityDependencyEntities
    ) {
        AgentSkillReleaseEntity row = Objects.requireNonNull(entity, "entity must not be null");
        List<AgentSkillDependency> skillDependencies = Objects.requireNonNull(
                        skillDependencyEntities,
                        "skillDependencyEntities must not be null"
                )
                .stream()
                .sorted(Comparator.comparing((AgentSkillReleaseSkillEntity dependency) -> dependency.sortNo)
                        .thenComparing(dependency -> dependency.id))
                .map(this::toSkillDependency)
                .toList();
        List<AgentSkillCapabilityDependency> capabilityDependencies = Objects.requireNonNull(
                        capabilityDependencyEntities,
                        "capabilityDependencyEntities must not be null"
                )
                .stream()
                .sorted(Comparator.comparing((AgentSkillReleaseCapabilityEntity dependency) -> dependency.sortNo)
                        .thenComparing(dependency -> dependency.id))
                .map(this::toCapabilityDependency)
                .toList();
        return rehydrateRelease(row, skillDependencies, capabilityDependencies);
    }

    private AgentSkillDependency toSkillDependency(AgentSkillReleaseSkillEntity entity) {
        AgentSkillReleaseSkillEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentSkillDependency(
                row.dependencyReleaseId,
                new AgentSkillRef(row.dependencySkillCode, row.dependencyReleaseNo)
        );
    }

    private AgentSkillCapabilityDependency toCapabilityDependency(AgentSkillReleaseCapabilityEntity entity) {
        AgentSkillReleaseCapabilityEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentSkillCapabilityDependency(
                row.capabilityVersionId,
                new AgentCapabilityRef(row.capabilityCode, row.capabilityVersion)
        );
    }

    private static void applyScope(AgentSkillDefinitionEntity entity, MetadataOwner scope) {
        entity.appId = scope.appId();
        entity.tenantId = scope.tenantId();
    }

    private static void applyScope(AgentSkillReleaseEntity entity, MetadataOwner scope) {
        entity.appId = scope.appId();
        entity.tenantId = scope.tenantId();
    }

    private static void applyScope(AgentSkillReleaseSkillEntity entity, MetadataOwner scope) {
        entity.appId = scope.appId();
        entity.tenantId = scope.tenantId();
    }

    private static void applyScope(AgentSkillReleaseCapabilityEntity entity, MetadataOwner scope) {
        entity.appId = scope.appId();
        entity.tenantId = scope.tenantId();
    }

    private static MetadataOwner scope(Long appId, Long tenantId) {
        return io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(appId, tenantId);
    }

    private static String skillContentJson(AgentSkillContent content) {
        AgentSkillContent aggregate = Objects.requireNonNull(content, "content must not be null");
        ObjectNode root = OBJECT_MAPPER.createObjectNode();
        root.put("body", aggregate.body());
        root.set("resourceRefs", aggregate.resourceRefs());
        root.set("applicability", aggregate.applicability());
        return AgentCanonicalJson.canonicalString(root);
    }

    private static AgentSkillContent skillContent(String json) {
        JsonNode root = readJson(json, "contentPayload");
        JsonNode body = root.get("body");
        if (body == null || !body.isTextual()) {
            throw new IllegalArgumentException("contentPayload.body must be a string");
        }
        return new AgentSkillContent(
                body.asText(),
                root.get("resourceRefs"),
                root.get("applicability")
        );
    }

    private static JsonNode readJson(String json, String field) {
        try {
            return OBJECT_MAPPER.readTree(Objects.requireNonNull(json, field + " must not be null"));
        } catch (JacksonException ex) {
            throw new IllegalArgumentException(field + " must be valid JSON", ex);
        }
    }

    private static Long requirePositive(Long value, String field) {
        if (value == null || value <= 0L) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static int requireNonNegative(int value, String field) {
        if (value < 0) {
            throw new IllegalArgumentException(field + " must not be negative");
        }
        return value;
    }

    private static Instant lastActionAt(Instant first, Instant... candidates) {
        Instant latest = Objects.requireNonNull(first, "first must not be null");
        for (Instant candidate : candidates) {
            if (candidate != null && candidate.isAfter(latest)) {
                latest = candidate;
            }
        }
        return latest;
    }

    public AgentSkillRelease toNativeRelease(AgentSkillReleaseEntity row) {
        return rehydrateRelease(row,
                AgentMetadataPersistenceSupport.readBindings(OBJECT_MAPPER, row.skillBindingsJson, io.saasforge.agent.core.skill.AgentSkillDependency.class),
                AgentMetadataPersistenceSupport.readBindings(OBJECT_MAPPER, row.capabilityBindingsJson, io.saasforge.agent.core.skill.AgentSkillCapabilityDependency.class));
    }

    private AgentSkillRelease rehydrateRelease(AgentSkillReleaseEntity row,
            List<io.saasforge.agent.core.skill.AgentSkillDependency> skillDependencies,
            List<io.saasforge.agent.core.skill.AgentSkillCapabilityDependency> capabilityDependencies) {
        return AgentSkillRelease.rehydrate(
                row.id,
                scope(row.appId, row.tenantId),
                row.definitionId,
                row.releaseNo,
                AgentSkillReleaseStatus.valueOf(row.status),
                skillContent(row.contentPayload),
                skillDependencies,
                capabilityDependencies,
                row.idempotencyKey,
                row.requestHash,
                row.contentHash,
                PrincipalType.valueOf(row.createdByType),
                row.createdById,
                row.createdAt,
                row.publishedByType == null ? null : PrincipalType.valueOf(row.publishedByType),
                row.publishedById,
                row.publishedAt,
                row.retiredByType == null ? null : PrincipalType.valueOf(row.retiredByType),
                row.retiredById,
                row.retiredAt,
                row.versionNo
        );
    }
}
