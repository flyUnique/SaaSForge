package io.saasforge.app.agent.studio;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.definition.AgentConversationExperience;
import io.saasforge.agent.core.definition.AgentReleaseCapabilityBinding;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.application.studio.AgentStudioShellService;
import io.saasforge.app.agent.web.AgentDefinitionResponses;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class AgentStudioResponses {

    private AgentStudioResponses() {
    }

    public record StudioShellResponse(
            boolean studioAvailable,
            boolean previewAvailable,
            DefinitionSummaryResponse definition,
            AgentStudioShellService.DraftSummary draft,
            AgentStudioShellService.PublishedSummary published,
            AgentStudioShellService.PermissionSummary permissions
    ) {
    }

    public record DefinitionSummaryResponse(
            Long definitionId,
            String code,
            String name,
            String description,
            @io.swagger.v3.oas.annotations.media.Schema(allowableValues = {"APP", "TENANT"}) String metadataScope,
            String status,
            int lastReleaseNo,
            long versionNo
    ) {
    }

    public record ResourcesResponse(
            List<AgentDefinitionResponses.ModelProfileResponse> models,
            List<AgentDefinitionResponses.CapabilityResponse> capabilities,
            List<io.saasforge.agent.core.skill.AgentSkillCatalogEntry> skills,
            List<io.saasforge.agent.core.skill.AgentSkillCatalogEntry> boundSkills,
            Long nextCapabilityVersionId, Long nextSkillDefinitionId
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DraftResponse(
            Long draftId,
            Long definitionId,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) String scope,
            boolean persisted,
            Long baseReleaseId,
            DraftContentResponse content,
            Long materializedReleaseId,
            Long materializedDraftVersionNo,
            String materializedContentHash,
            long versionNo,
            Instant updatedAt
    ) {
    }

    public record DraftContentResponse(
            String modelProfileCode,
            Map<String, Object> modelParameterOverrides,
            String systemInstruction,
            AgentDataClassification inputMessageClassification,
            AgentDataClassification outputMessageClassification,
            JsonNode outputSchema,
            AgentDefinitionResponses.RetentionPolicyResponse retentionPolicy,
            AgentDefinitionResponses.TimingPolicyResponse timingPolicy,
            Set<String> audiences,
            Set<PrincipalType> allowedPrincipalTypes,
            Set<AuthenticationMethod> allowedAuthenticationMethods,
            int maxModelTurns,
            int maxToolCalls,
            int maxWriteActions,
            long maxWallClockMillis,
            long maxInputTokens,
            long maxOutputTokens,
            long maxOutputBytes,
            AgentCapabilityRiskLevel minimumRiskLevel,
            AgentApprovalMode minimumApprovalMode,
            AgentConversationExperience conversationExperience,
            List<AgentReleaseCapabilityBinding> capabilityBindings,
            List<AgentReleaseSkillBinding> skillBindings
    ) {
    }

    public record ValidationIssueResponse(String section, String path, String code, String message) {
    }

    public record ValidationResponse(boolean valid, List<ValidationIssueResponse> issues) {
    }

    public record MaterializedReleaseResponse(
            Long releaseId,
            int releaseNo,
            String contentHash,
            long draftVersionNo,
            boolean reused
    ) {
    }

    public record PublishResponse(
            Long releaseId,
            int releaseNo,
            String contentHash,
            String aliasCode,
            Long aliasId,
            long aliasVersionNo
    ) {
    }

    public record VersionHistoryResponse(
            Long definitionId,
            List<AgentDefinitionResponses.ReleaseDetailResponse> releases,
            List<AgentDefinitionViews.AliasView> aliases
    ) {
    }

    public record PreviewRunResponse(
            Long threadId,
            Long inputMessageId,
            Long runId,
            Long asyncJobId,
            Long messageSequence,
            AgentRunStatus status,
            boolean threadCreated,
            boolean idempotentReplay
    ) {
    }

    public record ScheduleResponse(
            Long bindingId,
            Long scheduleId,
            Long definitionId,
            String name,
            String aliasName,
            String cronExpression,
            String timezone,
            String status,
            Instant nextTriggerAt,
            Instant lastTriggerAt,
            Map<String, Object> inputSummary
    ) {
    }

    public record PromptOptimizationResponse(
            Long invocationId,
            String optimizedPrompt,
            tools.jackson.databind.JsonNode explanation,
            boolean idempotent
    ) {
    }

    public record CopyDefinitionResponse(Long definitionId, Long draftId, long draftVersionNo) {
    }
}
