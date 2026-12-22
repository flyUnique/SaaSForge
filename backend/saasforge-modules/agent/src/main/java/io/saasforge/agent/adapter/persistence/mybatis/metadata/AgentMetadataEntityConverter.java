package io.saasforge.agent.adapter.persistence.mybatis.metadata;


import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityStatus;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.definition.AgentAlias;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentDefinition;
import io.saasforge.agent.core.definition.AgentDefinitionStatus;
import io.saasforge.agent.core.definition.AgentExecutionMode;
import io.saasforge.agent.core.definition.AgentConversationExperience;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding;
import io.saasforge.agent.core.definition.AgentReleaseContent;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public final class AgentMetadataEntityConverter {

    private static final ObjectMapper OBJECT_MAPPER = io.saasforge.common.json.JsonContractSupport.strictMapper();

    public AgentDefinitionEntity toDefinitionEntity(AgentDefinition definition) {
        AgentDefinition aggregate = Objects.requireNonNull(definition, "definition must not be null");
        AgentDefinitionEntity entity = new AgentDefinitionEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.agentCode = aggregate.code();
        entity.agentName = aggregate.name();
        entity.description = aggregate.description();
        entity.status = aggregate.status().name();
        entity.lastReleaseNo = aggregate.lastReleaseNo();
        entity.createdBy = aggregate.createdBy();
        entity.updatedBy = aggregate.updatedBy();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = lastActionAt(aggregate.createdAt(), aggregate.updatedAt());
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public AgentDefinition toDefinition(AgentDefinitionEntity entity) {
        AgentDefinitionEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentDefinition(
                row.id,
                scope(row.appId, row.tenantId),
                row.agentCode,
                row.agentName,
                row.description,
                AgentDefinitionStatus.valueOf(row.status),
                row.lastReleaseNo,
                row.createdBy,
                row.createdAt,
                row.updatedBy,
                row.updatedAt,
                row.versionNo
        );
    }

    public AgentReleaseEntity toReleaseEntity(AgentRelease release) {
        AgentRelease aggregate = Objects.requireNonNull(release, "release must not be null");
        AgentReleaseEntity entity = new AgentReleaseEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.definitionId = aggregate.definitionId();
        entity.releaseNo = aggregate.releaseNo();
        entity.idempotencyKey = aggregate.idempotencyKey();
        entity.requestHash = aggregate.requestHash();
        entity.status = aggregate.status().name();
        entity.contentPayload = releaseContentJson(aggregate.content());
        entity.contentHash = aggregate.contentHash();
        entity.validatedAt = aggregate.createdAt();
        entity.createdBy = aggregate.createdBy();
        entity.publishedBy = aggregate.publishedBy();
        entity.publishedAt = aggregate.publishedAt();
        entity.retiredBy = aggregate.retiredBy();
        entity.retiredAt = aggregate.retiredAt();
        entity.abandonedByType = aggregate.abandonedByType() == null ? null : aggregate.abandonedByType().name();
        entity.abandonedById = aggregate.abandonedById();
        entity.abandonedAt = aggregate.abandonedAt();
        entity.abandonmentReference = aggregate.abandonmentReference();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = lastActionAt(
                aggregate.createdAt(), aggregate.publishedAt(), aggregate.retiredAt(), aggregate.abandonedAt()
        );
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public AgentReleaseCapabilityEntity toReleaseCapabilityEntity(
            Long id,
            MetadataOwner scope,
            Long releaseId,
            AgentReleaseCapabilityBinding binding,
            int sortNo,
            Instant now
    ) {
        AgentReleaseCapabilityBinding aggregate = Objects.requireNonNull(binding, "binding must not be null");
        AgentReleaseCapabilityEntity entity = new AgentReleaseCapabilityEntity();
        entity.id = requirePositive(id, "id");
        applyScope(entity, Objects.requireNonNull(scope, "scope must not be null"));
        entity.agentReleaseId = requirePositive(releaseId, "releaseId");
        entity.capabilityVersionId = aggregate.capabilityVersionId();
        entity.sortNo = requireNonNegative(sortNo, "sortNo");
        entity.createdAt = Objects.requireNonNull(now, "now must not be null");
        entity.updatedAt = now;
        entity.capabilityCode = aggregate.capabilityRef().capabilityCode();
        entity.capabilityVersion = aggregate.capabilityRef().capabilityVersion();
        entity.riskLevel = aggregate.riskLevel().name();
        entity.minimumApprovalMode = aggregate.minimumApprovalMode().name();
        return entity;
    }

    public AgentReleaseSkillEntity toReleaseSkillEntity(
            Long id,
            MetadataOwner scope,
            Long releaseId,
            AgentReleaseSkillBinding binding,
            int sortNo,
            Instant now
    ) {
        AgentReleaseSkillBinding aggregate = Objects.requireNonNull(binding, "binding must not be null");
        AgentReleaseSkillEntity entity = new AgentReleaseSkillEntity();
        entity.id = requirePositive(id, "id");
        applyScope(entity, Objects.requireNonNull(scope, "scope must not be null"));
        entity.agentReleaseId = requirePositive(releaseId, "releaseId");
        entity.skillReleaseId = aggregate.skillReleaseId();
        entity.skillCode = aggregate.skillRef().skillCode();
        entity.skillReleaseNo = aggregate.skillRef().releaseNo();
        entity.skillContentHash = aggregate.contentHash();
        entity.sortNo = requireNonNegative(sortNo, "sortNo");
        entity.createdAt = Objects.requireNonNull(now, "now must not be null");
        entity.updatedAt = now;
        return entity;
    }

    public AgentRelease toRelease(AgentReleaseEntity entity, List<AgentReleaseCapabilityEntity> bindingEntities) {
        return toRelease(entity, bindingEntities, List.of());
    }

    public AgentRelease toRelease(
            AgentReleaseEntity entity,
            List<AgentReleaseCapabilityEntity> bindingEntities,
            List<AgentReleaseSkillEntity> skillBindingEntities
    ) {
        AgentReleaseEntity row = Objects.requireNonNull(entity, "entity must not be null");
        List<AgentReleaseCapabilityBinding> bindings = Objects.requireNonNull(
                        bindingEntities,
                        "bindingEntities must not be null"
                )
                .stream()
                .sorted(Comparator.comparing((AgentReleaseCapabilityEntity binding) -> binding.sortNo)
                        .thenComparing(binding -> binding.id))
                .map(this::toReleaseCapabilityBinding)
                .toList();
        List<AgentReleaseSkillBinding> skillBindings = Objects.requireNonNull(
                        skillBindingEntities,
                        "skillBindingEntities must not be null"
                )
                .stream()
                .sorted(Comparator.comparing((AgentReleaseSkillEntity binding) -> binding.sortNo)
                        .thenComparing(binding -> binding.id))
                .map(this::toReleaseSkillBinding)
                .toList();
        return rehydrateRelease(row, bindings, skillBindings);
    }

    public AgentAliasEntity toAliasEntity(AgentAlias alias) {
        AgentAlias aggregate = Objects.requireNonNull(alias, "alias must not be null");
        AgentAliasEntity entity = new AgentAliasEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.definitionId = aggregate.definitionId();
        entity.aliasCode = aggregate.code();
        entity.releaseId = aggregate.releaseId();
        entity.status = aggregate.status().name();
        entity.createdBy = aggregate.createdBy();
        entity.updatedBy = aggregate.updatedBy();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = lastActionAt(aggregate.createdAt(), aggregate.updatedAt());
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public AgentAlias toAlias(AgentAliasEntity entity) {
        AgentAliasEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentAlias(
                row.id,
                scope(row.appId, row.tenantId),
                row.definitionId,
                row.aliasCode,
                row.releaseId,
                AgentAliasStatus.valueOf(row.status),
                row.createdBy,
                row.createdAt,
                row.updatedBy,
                row.updatedAt,
                row.versionNo
        );
    }

    public AgentCapabilityEntity toCapabilityEntity(AgentCapability capability) {
        AgentCapability aggregate = Objects.requireNonNull(capability, "capability must not be null");
        AgentCapabilityEntity entity = new AgentCapabilityEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.capabilityCode = aggregate.code();
        entity.capabilityName = aggregate.name();
        entity.capabilityKind = aggregate.kind().name();
        entity.status = aggregate.status().name();
        entity.createdBy = aggregate.createdBy();
        entity.updatedBy = aggregate.updatedBy();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = lastActionAt(aggregate.createdAt(), aggregate.updatedAt());
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public AgentCapability toCapability(AgentCapabilityEntity entity) {
        AgentCapabilityEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentCapability(
                row.id,
                scope(row.appId, row.tenantId),
                row.capabilityCode,
                row.capabilityName,
                AgentCapabilityKind.valueOf(row.capabilityKind),
                AgentCapabilityStatus.valueOf(row.status),
                row.createdBy,
                row.createdAt,
                row.updatedBy,
                row.updatedAt,
                row.versionNo
        );
    }

    public AgentCapabilityVersionEntity toCapabilityVersionEntity(AgentCapabilityVersion version) {
        AgentCapabilityVersion aggregate = Objects.requireNonNull(version, "version must not be null");
        AgentCapabilityVersionEntity entity = new AgentCapabilityVersionEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.capabilityId = aggregate.capabilityId();
        entity.capabilityCode = aggregate.ref().capabilityCode();
        entity.capabilityVersion = aggregate.ref().capabilityVersion();
        entity.capabilityKind = aggregate.kind().name();
        entity.executionTarget = aggregate.executionTarget().name();
        entity.status = aggregate.status().name();
        entity.inputSchema = json(aggregate.inputSchema());
        entity.outputSchema = json(aggregate.outputSchema());
        entity.dataClassification = aggregate.dataClassification().name();
        entity.requiredPermissions = stringSetJson(aggregate.requiredPermissions());
        entity.allowedPrincipalTypes = enumSetJson(aggregate.allowedPrincipalTypes());
        entity.allowedAuthenticationMethods = enumSetJson(aggregate.allowedAuthenticationMethods());
        entity.audiences = stringSetJson(aggregate.audiences());
        entity.riskLevel = aggregate.riskLevel().name();
        entity.minimumApprovalMode = aggregate.minimumApprovalMode().name();
        entity.idempotencyMode = aggregate.idempotencyMode().name();
        entity.retryPolicyPayload = json(aggregate.retryPolicyPayload());
        entity.costModelPayload = json(aggregate.costModelPayload());
        entity.timeoutMillis = aggregate.timeoutMillis();
        entity.maxInputBytes = aggregate.maxInputBytes();
        entity.maxOutputBytes = aggregate.maxOutputBytes();
        entity.compensationCapabilityVersionId = aggregate.compensationCapabilityVersionId();
        entity.contentHash = aggregate.contentHash();
        entity.createdBy = aggregate.createdBy();
        entity.publishedAt = aggregate.publishedAt();
        entity.retiredBy = aggregate.retiredBy();
        entity.retiredAt = aggregate.retiredAt();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = aggregate.updatedAt();
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public AgentCapabilityVersion toCapabilityVersion(AgentCapabilityVersionEntity entity) {
        AgentCapabilityVersionEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentCapabilityVersion(
                row.id,
                scope(row.appId, row.tenantId),
                row.capabilityId,
                AgentCapabilityRef.of(row.capabilityCode, row.capabilityVersion),
                AgentCapabilityKind.valueOf(row.capabilityKind),
                AgentCapabilityExecutionTarget.valueOf(row.executionTarget),
                AgentCapabilityVersionStatus.valueOf(row.status),
                readJson(row.inputSchema, "inputSchema"),
                readJson(row.outputSchema, "outputSchema"),
                AgentDataClassification.valueOf(row.dataClassification),
                stringSet(row.requiredPermissions, "requiredPermissions"),
                enumSet(row.allowedPrincipalTypes, PrincipalType.class, "allowedPrincipalTypes"),
                enumSet(row.allowedAuthenticationMethods, AuthenticationMethod.class, "allowedAuthenticationMethods"),
                stringSet(row.audiences, "audiences"),
                AgentCapabilityRiskLevel.valueOf(row.riskLevel),
                AgentApprovalMode.valueOf(row.minimumApprovalMode),
                AgentCapabilityIdempotencyMode.valueOf(row.idempotencyMode),
                readJson(row.retryPolicyPayload, "retryPolicyPayload"),
                readJson(row.costModelPayload, "costModelPayload"),
                row.timeoutMillis,
                row.maxInputBytes,
                row.maxOutputBytes,
                row.compensationCapabilityVersionId,
                row.contentHash,
                row.createdBy,
                row.publishedAt,
                row.retiredBy,
                row.retiredAt,
                row.createdAt,
                row.updatedAt,
                row.versionNo
        );
    }

    public AgentPolicyEntity toPolicyEntity(AgentPolicy policy) {
        AgentPolicy aggregate = Objects.requireNonNull(policy, "policy must not be null");
        AgentPolicyEntity entity = new AgentPolicyEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.policyScope = aggregate.target().scope().name();
        entity.scopeRefId = aggregate.target().scopeRefId();
        entity.policyCode = aggregate.policyCode();
        entity.policyVersion = aggregate.policyVersion();
        entity.status = aggregate.status().name();
        entity.executionEnabled = aggregate.content().executionEnabled();
        entity.minimumRiskLevel = aggregate.content().minimumRiskLevel().name();
        entity.minimumApprovalMode = aggregate.content().minimumApprovalMode().name();
        entity.maxModelTurns = aggregate.content().maxModelTurns();
        entity.maxToolCalls = aggregate.content().maxToolCalls();
        entity.maxWriteActions = aggregate.content().maxWriteActions();
        entity.maxWallClockMillis = aggregate.content().maxWallClockMillis();
        entity.maxInputTokens = aggregate.content().maxInputTokens();
        entity.maxOutputTokens = aggregate.content().maxOutputTokens();
        entity.maxOutputBytes = aggregate.content().maxOutputBytes();
        entity.contentHash = aggregate.contentHash();
        entity.createdBy = aggregate.createdBy();
        entity.activatedBy = aggregate.activatedBy();
        entity.activatedAt = aggregate.activatedAt();
        entity.retiredBy = aggregate.retiredBy();
        entity.retiredAt = aggregate.retiredAt();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = lastActionAt(aggregate.createdAt(), aggregate.activatedAt(), aggregate.retiredAt());
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public AgentPolicy toPolicy(AgentPolicyEntity entity) {
        AgentPolicyEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentPolicy(
                row.id,
                scope(row.appId, row.tenantId),
                new AgentPolicyTarget(AgentPolicyScope.valueOf(row.policyScope), row.scopeRefId),
                row.policyCode,
                row.policyVersion,
                new AgentPolicyContent(
                        row.executionEnabled,
                        row.maxModelTurns,
                        row.maxToolCalls,
                        row.maxWriteActions,
                        row.maxWallClockMillis,
                        row.maxInputTokens,
                        row.maxOutputTokens,
                        row.maxOutputBytes,
                        AgentCapabilityRiskLevel.valueOf(row.minimumRiskLevel),
                        AgentApprovalMode.valueOf(row.minimumApprovalMode)
                ),
                row.contentHash,
                AgentPolicyStatus.valueOf(row.status),
                row.createdBy,
                row.createdAt,
                row.activatedBy,
                row.activatedAt,
                row.retiredBy,
                row.retiredAt,
                row.versionNo
        );
    }

    private AgentReleaseCapabilityBinding toReleaseCapabilityBinding(AgentReleaseCapabilityEntity entity) {
        AgentReleaseCapabilityEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentReleaseCapabilityBinding(
                row.capabilityVersionId,
                AgentCapabilityRef.of(row.capabilityCode, row.capabilityVersion),
                AgentCapabilityRiskLevel.valueOf(row.riskLevel),
                AgentApprovalMode.valueOf(row.minimumApprovalMode)
        );
    }

    private AgentReleaseSkillBinding toReleaseSkillBinding(AgentReleaseSkillEntity entity) {
        AgentReleaseSkillEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentReleaseSkillBinding(
                row.skillReleaseId,
                new AgentSkillRef(row.skillCode, row.skillReleaseNo),
                row.skillContentHash
        );
    }

    private static void applyScope(AgentDefinitionEntity entity, MetadataOwner scope) {
        entity.appId = scope.appId();
        entity.tenantId = scope.tenantId();
    }

    private static void applyScope(AgentReleaseEntity entity, MetadataOwner scope) {
        entity.appId = scope.appId();
        entity.tenantId = scope.tenantId();
    }

    private static void applyScope(AgentReleaseCapabilityEntity entity, MetadataOwner scope) {
        entity.appId = scope.appId();
        entity.tenantId = scope.tenantId();
    }

    private static void applyScope(AgentReleaseSkillEntity entity, MetadataOwner scope) {
        entity.appId = scope.appId();
        entity.tenantId = scope.tenantId();
    }

    private static void applyScope(AgentAliasEntity entity, MetadataOwner scope) {
        entity.appId = scope.appId();
        entity.tenantId = scope.tenantId();
    }

    private static void applyScope(AgentCapabilityEntity entity, MetadataOwner scope) {
        entity.appId = scope.appId();
        entity.tenantId = scope.tenantId();
    }

    private static void applyScope(AgentCapabilityVersionEntity entity, MetadataOwner scope) {
        entity.appId = scope.appId();
        entity.tenantId = scope.tenantId();
    }

    private static void applyScope(AgentPolicyEntity entity, MetadataOwner scope) {
        entity.appId = scope.appId();
        entity.tenantId = scope.tenantId();
    }

    private static MetadataOwner scope(Long appId, Long tenantId) {
        return io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(appId, tenantId);
    }

    private static String releaseContentJson(AgentReleaseContent content) {
        return json(releaseContentNode(content));
    }

    private static AgentReleaseContent releaseContent(String json) {
        JsonNode root = readJson(json, "contentPayload");
        JsonNode retention = requireObject(root, "retentionPolicy");
        JsonNode timing = requireObject(root, "timingPolicy");
        return new AgentReleaseContent(
                AgentExecutionMode.valueOf(text(root, "executionMode")),
                text(root, "modelProfileCode"),
                stringSet(root.get("requiredProviderCapabilities").toString(), "requiredProviderCapabilities"),
                text(root, "systemInstruction"),
                AgentDataClassification.valueOf(text(root, "inputMessageClassification")),
                AgentDataClassification.valueOf(text(root, "outputMessageClassification")),
                requireObject(root, "outputSchema"),
                new AgentRetentionPolicy(
                        Duration.ofMillis(longValue(retention, "messageContentMillis")),
                        Duration.ofMillis(longValue(retention, "toolArgumentsMillis")),
                        Duration.ofMillis(longValue(retention, "toolResultMillis")),
                        Duration.ofMillis(longValue(retention, "approvalFrozenArgumentsMillis"))
                ),
                new AgentTimingPolicy(Duration.ofMillis(longValue(timing, "approvalTtlMillis"))),
                stringSet(root.get("audiences").toString(), "audiences"),
                enumSet(root.get("allowedPrincipalTypes").toString(), PrincipalType.class, "allowedPrincipalTypes"),
                enumSet(root.get("allowedAuthenticationMethods").toString(), AuthenticationMethod.class, "allowedAuthenticationMethods"),
                intValue(root, "maxModelTurns"),
                intValue(root, "maxToolCalls"),
                intValue(root, "maxWriteActions"),
                longValue(root, "maxWallClockMillis"),
                longValue(root, "maxInputTokens"),
                longValue(root, "maxOutputTokens"),
                longValue(root, "maxOutputBytes"),
                AgentCapabilityRiskLevel.valueOf(text(root, "minimumRiskLevel")),
                AgentApprovalMode.valueOf(text(root, "minimumApprovalMode")),
                modelParameterOverrides(root.get("modelParameterOverrides")),
                conversationExperience(root.get("conversationExperience"))
        );
    }

    private static ObjectNode releaseContentNode(AgentReleaseContent content) {
        AgentReleaseContent aggregate = Objects.requireNonNull(content, "content must not be null");
        ObjectNode root = OBJECT_MAPPER.createObjectNode();
        root.put("executionMode", aggregate.executionMode().name());
        root.put("modelProfileCode", aggregate.modelProfileCode());
        addStringArray(root, "requiredProviderCapabilities", aggregate.requiredProviderCapabilities());
        root.put("systemInstruction", aggregate.systemInstruction());
        root.put("inputMessageClassification", aggregate.inputMessageClassification().name());
        root.put("outputMessageClassification", aggregate.outputMessageClassification().name());
        root.set("outputSchema", aggregate.outputSchema());
        ObjectNode retention = root.putObject("retentionPolicy");
        retention.put("messageContentMillis", aggregate.retentionPolicy().messageContent().toMillis());
        retention.put("toolArgumentsMillis", aggregate.retentionPolicy().toolArguments().toMillis());
        retention.put("toolResultMillis", aggregate.retentionPolicy().toolResult().toMillis());
        retention.put("approvalFrozenArgumentsMillis", aggregate.retentionPolicy().approvalFrozenArguments().toMillis());
        root.putObject("timingPolicy")
                .put("approvalTtlMillis", aggregate.timingPolicy().approvalTtl().toMillis());
        addStringArray(root, "audiences", aggregate.audiences());
        addEnumArray(root, "allowedPrincipalTypes", aggregate.allowedPrincipalTypes());
        addEnumArray(root, "allowedAuthenticationMethods", aggregate.allowedAuthenticationMethods());
        root.put("maxModelTurns", aggregate.maxModelTurns());
        root.put("maxToolCalls", aggregate.maxToolCalls());
        root.put("maxWriteActions", aggregate.maxWriteActions());
        root.put("maxWallClockMillis", aggregate.maxWallClockMillis());
        root.put("maxInputTokens", aggregate.maxInputTokens());
        root.put("maxOutputTokens", aggregate.maxOutputTokens());
        root.put("maxOutputBytes", aggregate.maxOutputBytes());
        root.put("minimumRiskLevel", aggregate.minimumRiskLevel().name());
        root.put("minimumApprovalMode", aggregate.minimumApprovalMode().name());
        root.set("modelParameterOverrides", OBJECT_MAPPER.valueToTree(aggregate.modelParameterOverrides()));
        root.set("conversationExperience", OBJECT_MAPPER.valueToTree(aggregate.conversationExperience()));
        return root;
    }

    private static Map<String, Object> modelParameterOverrides(JsonNode node) {
        requireFields(node, List.of());
        return OBJECT_MAPPER.convertValue(node, new TypeReference<>() { });
    }

    private static AgentConversationExperience conversationExperience(JsonNode node) {
        requireFields(node, List.of("avatarFileId", "prologue", "suggestedQuestions", "suggestReplies"));
        return OBJECT_MAPPER.convertValue(node, AgentConversationExperience.class);
    }

    private static void requireFields(JsonNode node, List<String> fields) {
        if (node == null || !node.isObject() || fields.stream().anyMatch(field -> !node.has(field))) {
            throw new IllegalArgumentException("Stored release must contain the complete current contract");
        }
    }

    private static String json(JsonNode node) {
        return io.saasforge.common.json.JsonContractSupport.canonicalJson(node);
    }

    private static JsonNode readJson(String json, String field) {
        try {
            return OBJECT_MAPPER.readTree(Objects.requireNonNull(json, field + " must not be null"));
        } catch (JacksonException ex) {
            throw new IllegalArgumentException(field + " must be valid JSON", ex);
        }
    }

    private static String stringSetJson(Set<String> values) {
        ArrayNode array = OBJECT_MAPPER.createArrayNode();
        values.forEach(array::add);
        return json(array);
    }

    private static <E extends Enum<E>> String enumSetJson(Set<E> values) {
        ArrayNode array = OBJECT_MAPPER.createArrayNode();
        values.forEach(value -> array.add(value.name()));
        return json(array);
    }

    private static Set<String> stringSet(String json, String field) {
        JsonNode node = readJson(json, field);
        if (!node.isArray()) {
            throw new IllegalArgumentException(field + " must be a JSON array");
        }
        LinkedHashSet<String> values = new LinkedHashSet<>();
        node.forEach(value -> values.add(value.asText()));
        return values;
    }

    private static <E extends Enum<E>> Set<E> enumSet(String json, Class<E> enumType, String field) {
        JsonNode node = readJson(json, field);
        if (!node.isArray()) {
            throw new IllegalArgumentException(field + " must be a JSON array");
        }
        LinkedHashSet<E> values = new LinkedHashSet<>();
        node.forEach(value -> values.add(Enum.valueOf(enumType, value.asText())));
        return values;
    }

    private static ObjectNode requireObject(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException(field + " must be a JSON object");
        }
        return ((ObjectNode) node).deepCopy();
    }

    private static String text(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || !node.isTextual()) {
            throw new IllegalArgumentException(field + " must be a JSON string");
        }
        return node.asText();
    }

    private static int intValue(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || !node.canConvertToInt()) {
            throw new IllegalArgumentException(field + " must be an integer");
        }
        return node.intValue();
    }

    private static long longValue(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || !node.canConvertToLong()) {
            throw new IllegalArgumentException(field + " must be a long");
        }
        return node.longValue();
    }

    private static void addStringArray(ObjectNode root, String field, Set<String> values) {
        ArrayNode array = root.putArray(field);
        values.forEach(array::add);
    }

    private static <E extends Enum<E>> void addEnumArray(ObjectNode root, String field, Set<E> values) {
        ArrayNode array = root.putArray(field);
        values.forEach(value -> array.add(value.name()));
    }

    private static Instant lastActionAt(Instant createdAt, Instant actionAt) {
        return lastActionAt(createdAt, actionAt, null);
    }

    private static Instant lastActionAt(Instant createdAt, Instant firstActionAt, Instant secondActionAt) {
        if (secondActionAt != null) {
            return secondActionAt;
        }
        if (firstActionAt != null) {
            return firstActionAt;
        }
        return createdAt;
    }

    private static Instant lastActionAt(
            Instant createdAt,
            Instant firstActionAt,
            Instant secondActionAt,
            Instant thirdActionAt
    ) {
        if (thirdActionAt != null) {
            return thirdActionAt;
        }
        return lastActionAt(createdAt, firstActionAt, secondActionAt);
    }

    private static Long requirePositive(Long value, String field) {
        if (value == null || value <= 0L) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    private static int requireNonNegative(int value, String field) {
        if (value < 0) {
            throw new IllegalArgumentException(field + " must be non-negative");
        }
        return value;
    }

    public AgentRelease toNativeRelease(AgentReleaseEntity row) {
        return rehydrateRelease(row,
                AgentMetadataPersistenceSupport.readBindings(OBJECT_MAPPER, row.capabilityBindingsJson, io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding.class),
                AgentMetadataPersistenceSupport.readBindings(OBJECT_MAPPER, row.skillBindingsJson, io.saasforge.agent.core.definition.AgentReleaseSkillBinding.class));
    }

    private AgentRelease rehydrateRelease(AgentReleaseEntity row,
            List<io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding> bindings,
            List<io.saasforge.agent.core.definition.AgentReleaseSkillBinding> skillBindings) {
        return AgentRelease.rehydrate(
                row.id,
                scope(row.appId, row.tenantId),
                row.definitionId,
                row.releaseNo,
                AgentReleaseStatus.valueOf(row.status),
                releaseContent(row.contentPayload),
                bindings,
                skillBindings,
                row.idempotencyKey,
                row.requestHash,
                row.contentHash,
                row.createdBy,
                row.createdAt,
                row.publishedBy,
                row.publishedAt,
                row.retiredBy,
                row.retiredAt,
                row.abandonedByType == null ? null : PrincipalType.valueOf(row.abandonedByType),
                row.abandonedById,
                row.abandonedAt,
                row.abandonmentReference,
                row.versionNo
        );
    }
}
