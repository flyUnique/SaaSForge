package io.saasforge.app.agent.web;

import io.saasforge.agent.application.thread.AgentConversationViews;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.run.AgentRunReplayMode;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStepStatus;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.List;

public final class AgentRuntimeResponses {

    private AgentRuntimeResponses() {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ThreadPageResponse(List<ThreadResponse> items, Long nextBeforeThreadId) {}

    public record ThreadCreationReceiptResponse(Long threadId, Long agentDefinitionId) {}

    public record ThreadResponse(
            Long threadId,
            Long agentDefinitionId,
            Long agentReleaseId,
            PrincipalType creatorPrincipalType,
            Long creatorPrincipalId,
            AuthenticationMethod authenticationMethod,
            Long lastMessageSequence,
            Instant createdAt,
            long versionNo,
            boolean idempotentReplay,
            Long latestRunId,
            String continuationBlockCode) {}

    public record RunSubmissionResponse(
            Long threadId,
            Long inputMessageId,
            Long runId,
            Long asyncJobId,
            Long messageSequence,
            AgentRunStatus status,
            boolean threadCreated,
            boolean idempotentReplay) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RunReplayResponse(
            Long replayId,
            Long sourceRunId,
            Long replayRunId,
            AgentRunReplayMode mode,
            String requestedByType,
            Long requestedById,
            Instant createdAt,
            RunSubmissionResponse submission) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MessagePageResponse(
            List<MessageSummaryResponse> items, Long nextBeforeSequenceExclusive) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ConversationSnapshotResponse(
            AgentConversationViews.Head head,
            List<ConversationMessageResponse> messages,
            List<AgentConversationViews.Turn> runs,
            Long nextBeforeSequenceExclusive,
            boolean assistantContentUnavailable) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ConversationMessageResponse(MessageSummaryResponse summary, JsonNode content) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MessageSummaryResponse(
            Long messageId,
            Long threadId,
            Long runId,
            Long messageSequence,
            AgentMessageRole role,
            AgentDataClassification dataClassification,
            String safeSummary,
            boolean contentAvailable,
            Instant retentionExpiresAt,
            Instant redactedAt,
            PrincipalType createdByType,
            Long createdById,
            Instant createdAt) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MessageDetailResponse(
            Long messageId,
            Long threadId,
            Long runId,
            Long messageSequence,
            AgentMessageRole role,
            AgentDataClassification dataClassification,
            String safeSummary,
            boolean contentAvailable,
            JsonNode content,
            Instant retentionExpiresAt,
            PrincipalType createdByType,
            Long createdById,
            Instant createdAt) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RunPageResponse(List<RunSummaryResponse> items, Long nextRunId) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RunSummaryResponse(
            Long runId,
            Long threadId,
            Long agentReleaseId,
            Long inputMessageId,
            Long asyncJobId,
            AgentRunStatus status,
            Long currentStepId,
            boolean approvalNeeded,
            Long lastEventSequence,
            Long finalMessageId,
            String safeErrorCode,
            Instant createdAt,
            Instant deadlineAt,
            Instant startedAt,
            Instant terminalAt,
            String traceId,
            long versionNo) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RunDetailResponse(
            RunSummaryResponse run,
            List<StepResponse> steps,
            List<ToolCallResponse> toolCalls,
            ResultResponse result) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StepResponse(
            Long stepId,
            Long runId,
            Long stepNo,
            AgentRunStepType type,
            AgentRunStepStatus status,
            String safeErrorCode,
            Instant createdAt,
            Instant startedAt,
            Instant terminalAt,
            long versionNo) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ToolCallResponse(
            Long toolCallId,
            Long runId,
            Long stepId,
            Long capabilityVersionId,
            String capabilityCode,
            int capabilityVersion,
            AgentCapabilityRiskLevel riskLevel,
            AgentApprovalMode minimumApprovalMode,
            AgentToolCallStatus status,
            Long approvalId,
            String safeErrorCode,
            Instant createdAt,
            Instant startedAt,
            Instant terminalAt,
            long versionNo) {}

    public record ResultResponse(
            Long resultId,
            Long runId,
            Long finalMessageId,
            Long modelObservationId,
            long stateRevision,
            String finalDigest,
            Instant acceptedAt) {}

    public record RunCancellationResponse(RunSummaryResponse run, boolean changed) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record EventPageResponse(List<EventResponse> items, Long nextAfterSequence) {}

    public record EventResponse(
            Long eventId,
            Long runId,
            Long sequence,
            String eventType,
            JsonNode safePayload,
            Instant createdAt) {}
}
