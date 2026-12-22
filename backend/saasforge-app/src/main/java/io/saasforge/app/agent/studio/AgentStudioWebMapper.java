package io.saasforge.app.agent.studio;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.studio.AgentDraftCommands;
import io.saasforge.agent.application.studio.AgentDefinitionCopyService;
import io.saasforge.agent.application.studio.AgentDraftViews;
import io.saasforge.agent.application.studio.AgentDraftMaterializationService;
import io.saasforge.agent.application.studio.AgentStudioPublishService;
import io.saasforge.agent.application.studio.AgentStudioRollbackService;
import io.saasforge.agent.application.studio.AgentStudioVersionQueryService;
import io.saasforge.agent.application.studio.AgentStudioShellService;
import io.saasforge.agent.application.SubmitAgentRunResult;
import io.saasforge.agent.core.definition.AgentConversationExperience;
import io.saasforge.agent.core.definition.AgentDraftContent;
import io.saasforge.agent.port.metadata.AgentStudioResourceValidationPort;
import io.saasforge.security.SecurityContext;
import io.saasforge.app.agent.schedule.AgentScheduleService;
import io.saasforge.app.agent.web.AgentDefinitionResponses;
import io.saasforge.app.agent.web.AgentDefinitionWebMapper;

import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class AgentStudioWebMapper {

    private final AgentDefinitionWebMapper definitionMapper = new AgentDefinitionWebMapper();

    public AgentStudioResponses.DefinitionSummaryResponse definitionSummary(
            AgentStudioShellService.DefinitionSummary summary
    ) {
        return new AgentStudioResponses.DefinitionSummaryResponse(
                summary.definitionId(), summary.code(), summary.name(), summary.description(), summary.scope(),
                summary.status(), summary.lastReleaseNo(), summary.versionNo()
        );
    }

    public AgentStudioResponses.ResourcesResponse resources(AgentStudioResourceCatalogService.Resources resources) {
        return new AgentStudioResponses.ResourcesResponse(
                resources.models().stream().map(definitionMapper::modelProfile).toList(),
                resources.capabilities().stream().map(definitionMapper::capability).toList(),
                resources.skills(), resources.boundSkills(), resources.nextCapabilityVersionId(), resources.nextSkillDefinitionId()
        );
    }

    private static final Set<String> FORBIDDEN_FIELDS = Set.of(
            "appId", "app_id", "tenantId", "tenant_id", "sourceAppId", "source_app_id",
            "userId", "user_id", "createdBy", "updatedBy", "providerCode", "modelName",
            "avatarUrl", "avatarFileId"
            , "releaseId", "agentReleaseId", "systemPrompt", "systemInstructionOverride",
            "provider", "toolUrl", "credential", "secret"
    );

    private final ObjectMapper strictMapper = new tools.jackson.databind.json.JsonMapper()
            .rebuild().findAndAddModules()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true).build();

    public AgentDraftCommands.SaveDraft toSaveDraft(
            SecurityContext context,
            Long definitionId,
            JsonNode body,
            AgentStudioResourceValidationPort resources
    ) {
        rejectForbiddenFields(body);
        AgentStudioRequests.SaveDraft request = read(body, AgentStudioRequests.SaveDraft.class);
        AgentDraftContent content = Objects.requireNonNull(request.content(), "content must not be null");
        Long avatarFileId = request.avatarFileCode() == null
                ? null
                : resources.resolveAvatarFileId(context, definitionId, request.avatarFileCode());
        boolean clearAvatar = Boolean.TRUE.equals(request.clearAvatar());
        if (avatarFileId != null && clearAvatar) {
            throw new IllegalArgumentException("avatarFileCode and clearAvatar cannot be used together");
        }
        AgentConversationExperience experience = content.conversationExperience();
        AgentDraftContent authorizedContent = new AgentDraftContent(
                content.modelProfileCode(), content.modelParameterOverrides(), content.systemInstruction(),
                content.inputMessageClassification(), content.outputMessageClassification(), content.outputSchema(),
                content.retentionPolicy(), content.timingPolicy(), content.audiences(), content.allowedPrincipalTypes(),
                content.allowedAuthenticationMethods(), content.maxModelTurns(), content.maxToolCalls(),
                content.maxWriteActions(), content.maxWallClockMillis(), content.maxInputTokens(),
                content.maxOutputTokens(), content.maxOutputBytes(), content.minimumRiskLevel(),
                content.minimumApprovalMode(),
                new AgentConversationExperience(
                        null,
                        experience.prologue(),
                        experience.suggestedQuestions(),
                        experience.suggestReplies()
                ),
                content.capabilityBindings(), content.skillBindings()
        );
        return new AgentDraftCommands.SaveDraft(
                nonNegativeLong(request.expectedVersionNo(), "expectedVersionNo"),
                request.mutationId(),
                authorizedContent,
                avatarFileId,
                clearAvatar
        );
    }

    public AgentDraftContent toValidateDraft(JsonNode body) {
        rejectForbiddenFields(body);
        AgentStudioRequests.ValidateDraft request = read(body, AgentStudioRequests.ValidateDraft.class);
        return Objects.requireNonNull(request.content(), "content must not be null");
    }

    public AgentDraftCommands.ResetDraft toResetDraft(JsonNode body) {
        rejectForbiddenFieldsExceptReleaseId(body);
        AgentStudioRequests.ResetDraft request = read(body, AgentStudioRequests.ResetDraft.class);
        return new AgentDraftCommands.ResetDraft(
                nonNegativeLong(request.expectedVersionNo(), "expectedVersionNo"),
                positiveLong(request.releaseId(), "releaseId"),
                request.mutationId()
        );
    }

    public AgentStudioResponses.DraftResponse draft(AgentDraftViews.DraftView view) {
        return new AgentStudioResponses.DraftResponse(
                view.draftId(), view.definitionId(), view.scope(), view.persisted(), view.baseReleaseId(),
                draftContent(view.content()), view.materializedReleaseId(), view.materializedDraftVersionNo(),
                view.materializedContentHash(), view.versionNo(), view.updatedAt()
        );
    }

    private AgentStudioResponses.DraftContentResponse draftContent(AgentDraftContent content) {
        return new AgentStudioResponses.DraftContentResponse(
                content.modelProfileCode(), content.modelParameterOverrides(), content.systemInstruction(),
                content.inputMessageClassification(), content.outputMessageClassification(), content.outputSchema(),
                new AgentDefinitionResponses.RetentionPolicyResponse(
                        content.retentionPolicy().messageContent().toString(),
                        content.retentionPolicy().toolArguments().toString(),
                        content.retentionPolicy().toolResult().toString(),
                        content.retentionPolicy().approvalFrozenArguments().toString()
                ),
                new AgentDefinitionResponses.TimingPolicyResponse(
                        content.timingPolicy().approvalTtl().toString()
                ),
                content.audiences(), content.allowedPrincipalTypes(), content.allowedAuthenticationMethods(),
                content.maxModelTurns(), content.maxToolCalls(), content.maxWriteActions(),
                content.maxWallClockMillis(), content.maxInputTokens(), content.maxOutputTokens(),
                content.maxOutputBytes(), content.minimumRiskLevel(), content.minimumApprovalMode(),
                content.conversationExperience(),
                content.capabilityBindings(), content.skillBindings()
        );
    }

    public AgentStudioResponses.ValidationResponse validation(AgentDraftViews.ValidationResult result) {
        return new AgentStudioResponses.ValidationResponse(
                result.valid(),
                result.issues().stream().map(issue -> new AgentStudioResponses.ValidationIssueResponse(
                        issue.section(), issue.path(), issue.code(), issue.message()
                )).toList()
        );
    }

    public long toExpectedDraftVersion(JsonNode body) {
        AgentStudioRequests.MaterializeDraft request = read(body, AgentStudioRequests.MaterializeDraft.class);
        return nonNegativeLong(request.expectedDraftVersionNo(), "expectedDraftVersionNo");
    }

    public AgentStudioPublishService.PublishDraft toPublishDraft(JsonNode body) {
        AgentStudioRequests.PublishDraft request = read(body, AgentStudioRequests.PublishDraft.class);
        return new AgentStudioPublishService.PublishDraft(
                nonNegativeLong(request.expectedDraftVersionNo(), "expectedDraftVersionNo"),
                request.aliasCode(),
                nonNegativeLong(request.expectedAliasVersionNo(), "expectedAliasVersionNo"),
                request.operationKey()
        );
    }

    public AgentStudioResponses.MaterializedReleaseResponse materialized(
            AgentDraftMaterializationService.MaterializedRelease result
    ) {
        return new AgentStudioResponses.MaterializedReleaseResponse(
                result.releaseId(), result.releaseNo(), result.contentHash(), result.draftVersionNo(), result.reused()
        );
    }

    public AgentStudioResponses.PublishResponse published(AgentStudioPublishService.PublishResult result) {
        return new AgentStudioResponses.PublishResponse(
                result.releaseId(), result.releaseNo(), result.contentHash(), result.aliasCode(), result.aliasId(),
                result.aliasVersionNo()
        );
    }

    public AgentStudioResponses.VersionHistoryResponse versions(
            AgentStudioVersionQueryService.VersionHistory result
    ) {
        return new AgentStudioResponses.VersionHistoryResponse(
                result.definitionId(), result.releases().stream().map(definitionMapper::releaseDetail).toList(), result.aliases()
        );
    }

    public AgentStudioRequests.PreviewRun toPreviewRun(JsonNode body) {
        rejectForbiddenFields(body);
        AgentStudioRequests.PreviewRun request = read(body, AgentStudioRequests.PreviewRun.class);
        Objects.requireNonNull(request.content(), "content must not be null");
        return request;
    }

    public long expectedDraftVersion(AgentStudioRequests.PreviewRun request) {
        return nonNegativeLong(request.expectedDraftVersionNo(), "expectedDraftVersionNo");
    }

    public Long optionalPositiveLong(String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        long parsed = nonNegativeLong(value, field);
        if (parsed == 0L) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return parsed;
    }

    public AgentStudioResponses.PreviewRunResponse preview(SubmitAgentRunResult result) {
        return new AgentStudioResponses.PreviewRunResponse(
                result.threadId(), result.inputMessageId(), result.runId(), result.asyncJobId(),
                (long) result.messageSequence(), result.status(), result.threadCreated(), result.idempotentReplay()
        );
    }

    public AgentScheduleService.CreateCommand toCreateSchedule(Long definitionId, JsonNode body) {
        rejectForbiddenFields(body);
        AgentStudioRequests.CreateSchedule request = read(body, AgentStudioRequests.CreateSchedule.class);
        return new AgentScheduleService.CreateCommand(
                definitionId, request.name(), request.aliasName(), request.cronExpression(), request.timezone(),
                Objects.requireNonNull(request.input(), "input must not be null"), request.enabled()
        );
    }

    public AgentStudioResponses.ScheduleResponse schedule(AgentScheduleService.View view) {
        return new AgentStudioResponses.ScheduleResponse(
                view.binding().id(), view.schedule().id(), view.binding().definitionId(),
                view.schedule().scheduleName(), view.binding().aliasName(), view.schedule().cronExpression(),
                view.schedule().timezone(), view.schedule().status().name(), view.schedule().nextTriggerAt(),
                view.schedule().lastTriggerAt(), strictMapper.convertValue(view.binding().safeSummary(), Map.class)
        );
    }

    public AgentStudioRequests.PromptOptimization toPromptOptimization(JsonNode body) {
        rejectForbiddenFields(body);
        return read(body, AgentStudioRequests.PromptOptimization.class);
    }

    public AgentDefinitionCopyService.CopyDefinition toCopyDefinition(JsonNode body) {
        rejectForbiddenFields(body);
        AgentStudioRequests.CopyDefinition request = read(body, AgentStudioRequests.CopyDefinition.class);
        AgentDefinitionCopyService.SourceType sourceType;
        try {
            sourceType = AgentDefinitionCopyService.SourceType.valueOf(
                    Objects.requireNonNull(request.sourceType(), "sourceType must not be null")
            );
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("sourceType must be DRAFT or RELEASE", ex);
        }
        return new AgentDefinitionCopyService.CopyDefinition(
                sourceType,
                request.sourceReleaseId() == null
                        ? null
                        : positiveLong(request.sourceReleaseId(), "sourceReleaseId"),
                request.code(),
                request.name(),
                request.description(),
                request.mutationId()
        );
    }

    public AgentStudioRollbackService.RollbackAlias toRollbackAlias(JsonNode body) {
        rejectForbiddenFieldsExceptReleaseId(body);
        AgentStudioRequests.RollbackAlias request = read(body, AgentStudioRequests.RollbackAlias.class);
        return new AgentStudioRollbackService.RollbackAlias(
                positiveLong(request.releaseId(), "releaseId"),
                request.aliasCode(),
                nonNegativeLong(request.expectedAliasVersionNo(), "expectedAliasVersionNo"),
                request.operationKey()
        );
    }

    public AgentStudioResponses.CopyDefinitionResponse copied(AgentDefinitionCopyService.CopyResult result) {
        return new AgentStudioResponses.CopyDefinitionResponse(
                result.definitionId(), result.draftId(), result.draftVersionNo()
        );
    }

    public AgentStudioResponses.PromptOptimizationResponse promptOptimization(
            AgentPromptOptimizationService.Result result
    ) {
        return new AgentStudioResponses.PromptOptimizationResponse(
                result.invocationId(), result.optimizedPrompt(), result.explanation(), result.idempotent()
        );
    }

    public long requiredPositiveLong(String value, String field) {
        Long parsed = optionalPositiveLong(value, field);
        if (parsed == null) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return parsed;
    }

    private long positiveLong(String value, String field) {
        return requiredPositiveLong(value, field);
    }

    public long requiredNonNegativeLong(String value, String field) {
        return nonNegativeLong(value, field);
    }

    private <T> T read(JsonNode body, Class<T> type) {
        try {
            return strictMapper.treeToValue(Objects.requireNonNull(body, "request body must not be null"), type);
        } catch (Exception ex) {
            throw new IllegalArgumentException("invalid Agent Studio request", ex);
        }
    }

    private static long nonNegativeLong(String value, String field) {
        try {
            long parsed = Long.parseLong(Objects.requireNonNull(value, field + " must not be null"));
            if (parsed < 0L) {
                throw new IllegalArgumentException(field + " must be non-negative");
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException(field + " must be a non-negative decimal", ex);
        }
    }

    private static void rejectForbiddenFields(JsonNode node) {
        rejectForbiddenFields(node, false);
    }

    private static void rejectForbiddenFieldsExceptReleaseId(JsonNode node) {
        rejectForbiddenFields(node, true);
    }

    private static void rejectForbiddenFields(JsonNode node, boolean allowReleaseId) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (FORBIDDEN_FIELDS.contains(field.getKey())
                        && !(allowReleaseId && "releaseId".equals(field.getKey()))
                        && !("avatarFileId".equals(field.getKey()) && field.getValue().isNull())) {
                    throw new IllegalArgumentException("client field is not allowed: " + field.getKey());
                }
                rejectForbiddenFields(field.getValue(), allowReleaseId);
            }
        } else if (node.isArray()) {
            node.forEach(child -> rejectForbiddenFields(child, allowReleaseId));
        }
    }
}
