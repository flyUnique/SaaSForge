package io.saasforge.app.agent.web;


import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.policy.AgentRetentionPolicy;
import io.saasforge.agent.core.policy.AgentTimingPolicy;
import io.saasforge.agent.core.skill.AgentSkillRef;

import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public final class AgentDefinitionWebMapper {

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
            "provider",
            "providerCode",
            "modelName",
            "executionMode",
            "requiredProviderCapabilities",
            "toolUrl",
            "credential",
            "secret",
            "runtimePrompt",
            "systemPromptOverride"
    );

    private final ObjectMapper strictMapper;
    private final boolean studioAvailable;
    private final boolean previewAvailable;

    public AgentDefinitionWebMapper() {
        this(false, false);
    }

    public AgentDefinitionWebMapper(boolean studioAvailable, boolean previewAvailable) {
        this.studioAvailable = studioAvailable;
        this.previewAvailable = previewAvailable;
        this.strictMapper = new tools.jackson.databind.json.JsonMapper()
                .rebuild().findAndAddModules()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true).build();
    }

    public AgentDefinitionCommands.CreateDefinition toCreateDefinition(JsonNode body) {
        AgentDefinitionRequests.CreateDefinition request = read(body, AgentDefinitionRequests.CreateDefinition.class);
        return new AgentDefinitionCommands.CreateDefinition(
                scope(request.scope()),
                request.code(),
                request.name(),
                request.description()
        );
    }

    public AgentDefinitionCommands.CreateRelease toCreateRelease(Long definitionId, JsonNode body) {
        AgentDefinitionRequests.CreateRelease request = read(body, AgentDefinitionRequests.CreateRelease.class);
        AgentDefinitionRequests.AgentRetentionPolicyRequest retention = Objects.requireNonNull(
                request.retentionPolicy(),
                "retentionPolicy must not be null"
        );
        AgentDefinitionRequests.AgentTimingPolicyRequest timing = Objects.requireNonNull(
                request.timingPolicy(),
                "timingPolicy must not be null"
        );
        return new AgentDefinitionCommands.CreateRelease(
                scope(request.scope()),
                definitionId,
                request.systemInstruction(),
                request.modelProfileCode(),
                request.inputMessageClassification(),
                request.outputMessageClassification(),
                request.outputSchema(),
                new AgentRetentionPolicy(
                        positiveDuration(retention.messageContent(), "retentionPolicy.messageContent"),
                        positiveDuration(retention.toolArguments(), "retentionPolicy.toolArguments"),
                        positiveDuration(retention.toolResult(), "retentionPolicy.toolResult"),
                        positiveDuration(retention.approvalFrozenArguments(), "retentionPolicy.approvalFrozenArguments")
                ),
                new AgentTimingPolicy(positiveDuration(timing.approvalTtl(), "timingPolicy.approvalTtl")),
                request.capabilityRefs() == null ? Set.of() : request.capabilityRefs().stream()
                        .map(ref -> AgentCapabilityRef.of(ref.capabilityCode(), ref.capabilityVersion()))
                        .collect(java.util.stream.Collectors.toSet()),
                request.skillRefs() == null ? Set.of() : request.skillRefs().stream()
                        .map(ref -> new AgentSkillRef(ref.skillCode(), ref.releaseNo()))
                        .collect(java.util.stream.Collectors.toSet()),
                request.audiences(),
                request.allowedPrincipalTypes(),
                request.allowedAuthenticationMethods(),
                request.maxModelTurns(),
                request.maxToolCalls(),
                request.maxWriteActions(),
                positiveLong(request.maxWallClockMillis(), "maxWallClockMillis"),
                positiveLong(request.maxInputTokens(), "maxInputTokens"),
                positiveLong(request.maxOutputTokens(), "maxOutputTokens"),
                positiveLong(request.maxOutputBytes(), "maxOutputBytes"),
                request.minimumRiskLevel(),
                request.minimumApprovalMode(),
                request.idempotencyKey()
        );
    }

    public AgentDefinitionCommands.PublishRelease toPublishRelease(
            Long definitionId,
            Long releaseId,
            JsonNode body
    ) {
        AgentDefinitionRequests.PublishRelease request = read(body, AgentDefinitionRequests.PublishRelease.class);
        return new AgentDefinitionCommands.PublishRelease(
                scope(request.scope()),
                definitionId,
                releaseId,
                nonNegativeLong(request.expectedVersionNo(), "expectedVersionNo")
        );
    }

    public AgentDefinitionCommands.PutAlias toPutAlias(
            Long definitionId,
            String aliasCode,
            JsonNode body
    ) {
        AgentDefinitionRequests.PutAlias request = read(body, AgentDefinitionRequests.PutAlias.class);
        return new AgentDefinitionCommands.PutAlias(
                scope(request.scope()),
                definitionId,
                aliasCode,
                positiveLong(request.releaseId(), "releaseId"),
                nonNegativeLong(request.expectedVersionNo(), "expectedVersionNo")
        );
    }

    public AgentDefinitionResponses.DefinitionPageResponse definitionPage(
            AgentDefinitionViews.DefinitionPage page
    ) {
        return new AgentDefinitionResponses.DefinitionPageResponse(
                page.items().stream().map(this::definitionSummary).toList(),
                page.nextDefinitionId()
        );
    }

    public AgentDefinitionResponses.DefinitionDetailResponse definitionDetail(
            AgentDefinitionViews.DefinitionDetail detail
    ) {
        return new AgentDefinitionResponses.DefinitionDetailResponse(
                definitionSummary(detail.definition()),
                detail.releases().stream().map(this::releaseDetail).toList(),
                detail.aliases().stream().map(this::alias).toList()
        );
    }

    public AgentDefinitionResponses.ReleaseDetailResponse releaseDetail(
            AgentDefinitionViews.ReleaseDetail release
    ) {
        AgentDefinitionViews.ReleaseContentView content = release.content();
        return new AgentDefinitionResponses.ReleaseDetailResponse(
                release.releaseId(),
                release.definitionId(),
                release.scope(),
                release.releaseNo(),
                release.status(),
                new AgentDefinitionResponses.ReleaseContentResponse(
                        content.modelProfileCode(),
                        content.requiredProviderCapabilities(),
                        content.inputMessageClassification(),
                        content.outputMessageClassification(),
                        content.outputSchemaDigest(),
                        new AgentDefinitionResponses.RetentionPolicyResponse(
                                content.retentionPolicy().messageContent(),
                                content.retentionPolicy().toolArguments(),
                                content.retentionPolicy().toolResult(),
                                content.retentionPolicy().approvalFrozenArguments()
                        ),
                        new AgentDefinitionResponses.TimingPolicyResponse(content.timingPolicy().approvalTtl()),
                        content.audiences(),
                        content.allowedPrincipalTypes(),
                        content.allowedAuthenticationMethods(),
                        content.maxModelTurns(),
                        content.maxToolCalls(),
                        content.maxWriteActions(),
                        content.maxWallClockMillis(),
                        content.maxInputTokens(),
                        content.maxOutputTokens(),
                        content.maxOutputBytes(),
                        content.minimumRiskLevel(),
                        content.minimumApprovalMode(),
                        content.systemInstructionPresent(),
                        content.systemInstructionBytes(),
                        content.systemInstructionDigest()
                ),
                release.capabilityBindings().stream().map(this::capabilityBinding).toList(),
                release.skillBindings().stream().map(this::skillBinding).toList(),
                release.idempotencyKey(),
                release.requestHash(),
                release.contentHash(),
                release.createdBy(),
                release.createdAt(),
                release.publishedBy(),
                release.publishedAt(),
                release.retiredBy(),
                release.retiredAt(),
                release.versionNo()
        );
    }

    public AgentDefinitionResponses.AliasResponse alias(AgentDefinitionViews.AliasView alias) {
        return new AgentDefinitionResponses.AliasResponse(
                alias.aliasId(),
                alias.definitionId(),
                alias.aliasCode(),
                alias.releaseId(),
                alias.status(),
                alias.createdBy(),
                alias.createdAt(),
                alias.updatedBy(),
                alias.updatedAt(),
                alias.versionNo()
        );
    }

    public AgentDefinitionResponses.CapabilityPageResponse capabilityPage(
            AgentDefinitionViews.CapabilityPage page
    ) {
        return new AgentDefinitionResponses.CapabilityPageResponse(
                page.items().stream().map(this::capability).toList(),
                page.nextCapabilityVersionId()
        );
    }

    public AgentDefinitionResponses.ModelProfileResponse modelProfile(
            AgentDefinitionViews.ModelProfileView profile
    ) {
        return new AgentDefinitionResponses.ModelProfileResponse(
                profile.code(),
                profile.maxInputTokens(),
                profile.maxOutputTokens()
        );
    }

    private AgentDefinitionResponses.DefinitionSummaryResponse definitionSummary(
            AgentDefinitionViews.DefinitionSummary definition
    ) {
        return new AgentDefinitionResponses.DefinitionSummaryResponse(
                definition.definitionId(),
                definition.scope(),
                definition.code(),
                definition.name(),
                definition.description(),
                definition.status(),
                definition.lastReleaseNo(),
                studioAvailable,
                previewAvailable,
                definition.versionNo(),
                definition.createdAt(),
                definition.updatedAt()
        );
    }

    private AgentDefinitionResponses.CapabilityBindingResponse capabilityBinding(
            AgentDefinitionViews.CapabilityBindingView binding
    ) {
        return new AgentDefinitionResponses.CapabilityBindingResponse(
                binding.capabilityVersionId(),
                binding.capabilityCode(),
                binding.capabilityVersion(),
                binding.riskLevel(),
                binding.minimumApprovalMode()
        );
    }

    private AgentDefinitionResponses.SkillBindingResponse skillBinding(
            AgentDefinitionViews.SkillBindingView binding
    ) {
        return new AgentDefinitionResponses.SkillBindingResponse(
                binding.skillReleaseId(),
                binding.skillCode(),
                binding.releaseNo(),
                binding.contentHash()
        );
    }

    public AgentDefinitionResponses.CapabilityResponse capability(AgentDefinitionViews.CapabilityView capability) {
        return new AgentDefinitionResponses.CapabilityResponse(
                capability.capabilityVersionId(),
                capability.scope(),
                capability.capabilityCode(),
                capability.capabilityVersion(),
                capability.executionTarget(),
                capability.status(),
                capability.dataClassification(),
                capability.requiredPermissions(),
                capability.allowedPrincipalTypes(),
                capability.allowedAuthenticationMethods(),
                capability.audiences(),
                capability.riskLevel(),
                capability.minimumApprovalMode(),
                capability.idempotencyMode(),
                capability.timeoutMillis(),
                capability.maxInputBytes(),
                capability.maxOutputBytes(),
                capability.contentHash(),
                capability.publishedAt()
        );
    }

    private <T> T read(JsonNode body, Class<T> type) {
        Objects.requireNonNull(body, "request body must not be null");
        rejectForbiddenFields(body);
        try {
            return strictMapper.treeToValue(body, type);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("invalid agent request: " + ex.getOriginalMessage(), ex);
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
                    throw new IllegalArgumentException("field is not accepted by agent management API: " + field.getKey());
                }
                rejectForbiddenFields(field.getValue());
            }
            return;
        }
        if (node.isArray()) {
            node.forEach(AgentDefinitionWebMapper::rejectForbiddenFields);
        }
    }

    private static io.saasforge.metadata.MetadataScope scope(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("scope must not be blank");
        }
        return io.saasforge.metadata.MetadataScope.valueOf(value.trim());
    }

    private static Duration positiveDuration(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        Duration duration = Duration.parse(value.trim());
        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return duration;
    }

    private static long positiveLong(String value, String field) {
        long parsed = parseLong(value, field);
        if (parsed <= 0L) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return parsed;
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
