package io.saasforge.app.agent.studio;

import io.saasforge.agent.core.definition.AgentDraftContent;
import tools.jackson.databind.JsonNode;

public final class AgentStudioRequests {

    private AgentStudioRequests() {
    }

    public record SaveDraft(
            String expectedVersionNo,
            String mutationId,
            String avatarFileCode,
            Boolean clearAvatar,
            AgentDraftContent content
    ) {
    }

    public record ValidateDraft(AgentDraftContent content) {
    }

    public record ResetDraft(String expectedVersionNo, String releaseId, String mutationId) {
    }

    public record MaterializeDraft(String expectedDraftVersionNo) {
    }

    public record PublishDraft(
            String expectedDraftVersionNo,
            String aliasCode,
            String expectedAliasVersionNo,
            String operationKey
    ) {
    }

    public record PreviewRun(
            String expectedDraftVersionNo,
            String threadId,
            String idempotencyKey,
            JsonNode content
    ) {
    }

    public record CreateSchedule(
            String name,
            String aliasName,
            String cronExpression,
            String timezone,
            JsonNode input,
            boolean enabled
    ) {
    }

    public record PromptOptimization(
            String instruction,
            String goal,
            String idempotencyKey
    ) {
    }

    public record CopyDefinition(
            String sourceType,
            String sourceReleaseId,
            String code,
            String name,
            String description,
            String mutationId
    ) {
    }

    public record RollbackAlias(
            String releaseId,
            String aliasCode,
            String expectedAliasVersionNo,
            String operationKey
    ) {
    }
}
