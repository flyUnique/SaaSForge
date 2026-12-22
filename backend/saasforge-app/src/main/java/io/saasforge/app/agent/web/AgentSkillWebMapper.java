package io.saasforge.app.agent.web;


import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.skill.AgentSkillCommands;
import io.saasforge.agent.application.skill.AgentSkillViews;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.skill.AgentSkillRef;

import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class AgentSkillWebMapper {

    private static final Pattern DECIMAL = Pattern.compile("^[0-9]+$");
    private static final Set<String> FORBIDDEN_FIELDS = Set.of(
            "appId",
            "app_id",
            "tenantId",
            "tenant_id",
            "sourceAppId",
            "source_app_id",
            "userId",
            "user_id",
            "createdBy",
            "created_by",
            "createdById",
            "createdByType",
            "updatedBy",
            "updated_by",
            "updatedById",
            "updatedByType",
            "actorId",
            "actor_id",
            "secret",
            "secrets",
            "credential",
            "credentials",
            "rawContent"
    );

    private final ObjectMapper strictMapper;

    public AgentSkillWebMapper() {
        this.strictMapper = new tools.jackson.databind.json.JsonMapper()
                .rebuild().findAndAddModules()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true).build();
    }

    public AgentSkillCommands.CreateDefinition toCreateDefinition(JsonNode body) {
        AgentSkillRequests.CreateDefinition request = read(body, AgentSkillRequests.CreateDefinition.class);
        return new AgentSkillCommands.CreateDefinition(
                scope(request.scope()),
                request.code(),
                request.name(),
                request.description()
        );
    }

    public AgentSkillCommands.CreateRelease toCreateRelease(Long definitionId, JsonNode body) {
        AgentSkillRequests.CreateRelease request = read(body, AgentSkillRequests.CreateRelease.class);
        return new AgentSkillCommands.CreateRelease(
                scope(request.scope()),
                definitionId,
                request.body(),
                Objects.requireNonNull(request.resourceRefs(), "resourceRefs must not be null"),
                Objects.requireNonNull(request.applicability(), "applicability must not be null"),
                request.skillRefs() == null ? Set.of() : request.skillRefs().stream()
                        .map(ref -> new AgentSkillRef(ref.skillCode(), ref.releaseNo()))
                        .collect(Collectors.toSet()),
                request.capabilityRefs() == null ? Set.of() : request.capabilityRefs().stream()
                        .map(ref -> AgentCapabilityRef.of(ref.capabilityCode(), ref.capabilityVersion()))
                        .collect(Collectors.toSet()),
                request.idempotencyKey()
        );
    }

    public AgentSkillCommands.PublishRelease toPublishRelease(
            Long definitionId,
            Long releaseId,
            JsonNode body
    ) {
        AgentSkillRequests.ChangeReleaseStatus request = read(body, AgentSkillRequests.ChangeReleaseStatus.class);
        return new AgentSkillCommands.PublishRelease(
                scope(request.scope()),
                definitionId,
                releaseId,
                nonNegativeLong(request.expectedVersionNo(), "expectedVersionNo")
        );
    }

    public AgentSkillCommands.ReleaseAction toReleaseAction(
            Long definitionId,
            Long releaseId,
            JsonNode body
    ) {
        var request = lifecycleAction(body);
        return new AgentSkillCommands.ReleaseAction(
                scope(request.scope()), definitionId, releaseId,
                nonNegativeLong(request.expectedVersionNo(), "expectedVersionNo"),
                request.reason(), request.idempotencyKey());
    }

    public AgentSkillCommands.DeleteEmpty toDeleteEmpty(Long definitionId, JsonNode body) {
        var request = lifecycleAction(body);
        return new AgentSkillCommands.DeleteEmpty(
                scope(request.scope()), definitionId,
                nonNegativeLong(request.expectedVersionNo(), "expectedVersionNo"),
                request.reason(), request.idempotencyKey());
    }

    private AgentSkillRequests.SkillLifecycleRequest lifecycleAction(JsonNode body) {
        for (String field : java.util.List.of("metadataScope", "expectedVersionNo", "reason", "idempotencyKey")) {
            if (!body.path(field).isTextual()) {
                throw new IllegalArgumentException(field + " must be a string");
            }
        }
        return read(body, AgentSkillRequests.SkillLifecycleRequest.class);
    }

    public AgentSkillResponses.DefinitionPageResponse definitionPage(AgentSkillViews.DefinitionPage page) {
        return new AgentSkillResponses.DefinitionPageResponse(
                page.items().stream().map(this::definitionSummary).toList(),
                page.nextDefinitionId()
        );
    }

    public AgentSkillResponses.DefinitionDetailResponse definitionDetail(AgentSkillViews.DefinitionDetail detail) {
        return new AgentSkillResponses.DefinitionDetailResponse(
                definitionSummary(detail.summary()),
                detail.releases().stream().map(this::releaseDetail).toList()
        );
    }

    public AgentSkillResponses.SkillOperationResponse operation(AgentSkillViews.Operation result) {
        return new AgentSkillResponses.SkillOperationResponse(result.operationId(), result.idempotencyKey(), result.action(),
                result.metadataScope(), result.definitionId(), result.releaseId(), result.status(),
                result.versionNo(), result.occurredAt());
    }

    public AgentSkillResponses.ReleaseDetailResponse releaseDetail(AgentSkillViews.ReleaseDetail release) {
        return new AgentSkillResponses.ReleaseDetailResponse(
                release.releaseId(),
                release.definitionId(),
                release.scope(),
                release.releaseNo(),
                release.status(),
                release.bodyAvailable(),
                release.bodyBytes(),
                release.bodyDigest(),
                release.resourcesDigest(),
                release.applicabilityDigest(),
                release.skillDependencies().stream().map(this::skillDependency).toList(),
                release.capabilityDependencies().stream().map(this::capabilityDependency).toList(),
                release.idempotencyKey(),
                release.requestHash(),
                release.contentHash(),
                release.createdByType(),
                release.createdById(),
                release.createdAt(),
                release.publishedByType(),
                release.publishedById(),
                release.publishedAt(),
                release.retiredByType(),
                release.retiredById(),
                release.retiredAt(),
                release.versionNo()
        );
    }

    private AgentSkillResponses.DefinitionSummaryResponse definitionSummary(
            AgentSkillViews.DefinitionSummary definition
    ) {
        return new AgentSkillResponses.DefinitionSummaryResponse(
                definition.definitionId(),
                definition.scope(),
                definition.skillCode(),
                definition.skillName(),
                definition.description(),
                definition.status(),
                definition.lastReleaseNo(),
                definition.versionNo(),
                definition.createdAt(),
                definition.updatedAt()
        );
    }

    private AgentSkillResponses.SkillDependencyResponse skillDependency(
            AgentSkillViews.SkillDependencyView dependency
    ) {
        return new AgentSkillResponses.SkillDependencyResponse(
                dependency.skillReleaseId(),
                dependency.skillCode(),
                dependency.releaseNo()
        );
    }

    private AgentSkillResponses.CapabilityDependencyResponse capabilityDependency(
            AgentSkillViews.CapabilityDependencyView dependency
    ) {
        return new AgentSkillResponses.CapabilityDependencyResponse(
                dependency.capabilityVersionId(),
                dependency.capabilityCode(),
                dependency.capabilityVersion()
        );
    }

    private <T> T read(JsonNode body, Class<T> type) {
        Objects.requireNonNull(body, "request body must not be null");
        rejectForbiddenFields(body);
        try {
            return strictMapper.treeToValue(body, type);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("invalid agent skill request: " + ex.getOriginalMessage(), ex);
        }
    }

    private static void rejectForbiddenFields(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (FORBIDDEN_FIELDS.contains(field.getKey())) {
                    throw new IllegalArgumentException("field is not accepted by agent skill API: " + field.getKey());
                }
                rejectForbiddenFields(field.getValue());
            }
            return;
        }
        if (node.isArray()) {
            node.forEach(AgentSkillWebMapper::rejectForbiddenFields);
        }
    }

    private static io.saasforge.metadata.MetadataScope scope(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("scope must not be blank");
        }
        return io.saasforge.metadata.MetadataScope.valueOf(value.trim());
    }

    private static long nonNegativeLong(String value, String field) {
        long parsed = parseLong(value, field);
        if (parsed < 0L) {
            throw new IllegalArgumentException(field + " must not be negative");
        }
        return parsed;
    }

    private static long parseLong(String value, String field) {
        if (value == null || !DECIMAL.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " must be a decimal string");
        }
        return Long.parseLong(value);
    }
}
