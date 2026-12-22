package io.saasforge.agent.application.query;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStepStatus;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class AgentRuntimeViews {

    private AgentRuntimeViews() {}

    public record ThreadPage(List<ThreadView> items, Long nextBeforeThreadId) {
        public ThreadPage {
            items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
        }
    }

    public record ThreadView(
            Long threadId,
            Long agentDefinitionId,
            Long agentReleaseId,
            PrincipalType creatorPrincipalType,
            Long creatorPrincipalId,
            AuthenticationMethod authenticationMethod,
            int lastMessageSequence,
            Instant createdAt,
            long versionNo,
            boolean idempotentReplay,
            AgentDataClassification inputMessageClassification,
            Duration messageRetention,
            Duration runDeadline,
            Long latestRunId,
            String continuationBlockCode) {
        public ThreadView(
                Long threadId,
                Long agentDefinitionId,
                Long agentReleaseId,
                PrincipalType creatorPrincipalType,
                Long creatorPrincipalId,
                AuthenticationMethod authenticationMethod,
                int lastMessageSequence,
                Instant createdAt,
                long versionNo,
                boolean idempotentReplay,
                AgentDataClassification inputMessageClassification,
                Duration messageRetention,
                Duration runDeadline) {
            this(
                    threadId,
                    agentDefinitionId,
                    agentReleaseId,
                    creatorPrincipalType,
                    creatorPrincipalId,
                    authenticationMethod,
                    lastMessageSequence,
                    createdAt,
                    versionNo,
                    idempotentReplay,
                    inputMessageClassification,
                    messageRetention,
                    runDeadline,
                    null,
                    null);
        }

        public ThreadView withRuntimeState(Long runId, String blockCode) {
            return new ThreadView(
                    threadId,
                    agentDefinitionId,
                    agentReleaseId,
                    creatorPrincipalType,
                    creatorPrincipalId,
                    authenticationMethod,
                    lastMessageSequence,
                    createdAt,
                    versionNo,
                    idempotentReplay,
                    inputMessageClassification,
                    messageRetention,
                    runDeadline,
                    runId,
                    blockCode);
        }

        public ThreadView(
                Long threadId,
                Long agentDefinitionId,
                Long agentReleaseId,
                PrincipalType creatorPrincipalType,
                Long creatorPrincipalId,
                AuthenticationMethod authenticationMethod,
                int lastMessageSequence,
                Instant createdAt,
                long versionNo,
                boolean idempotentReplay) {
            this(
                    threadId,
                    agentDefinitionId,
                    agentReleaseId,
                    creatorPrincipalType,
                    creatorPrincipalId,
                    authenticationMethod,
                    lastMessageSequence,
                    createdAt,
                    versionNo,
                    idempotentReplay,
                    AgentDataClassification.CONFIDENTIAL,
                    Duration.ofDays(7),
                    Duration.ofMinutes(15));
        }

        public ThreadView {
            if (latestRunId != null) {
                latestRunId = AgentContracts.requirePositiveId(latestRunId, "latestRunId");
            }
            threadId = AgentContracts.requirePositiveId(threadId, "threadId");
            agentDefinitionId =
                    AgentContracts.requirePositiveId(agentDefinitionId, "agentDefinitionId");
            agentReleaseId = AgentContracts.requirePositiveId(agentReleaseId, "agentReleaseId");
            Objects.requireNonNull(creatorPrincipalType, "creatorPrincipalType must not be null");
            creatorPrincipalId =
                    AgentContracts.requirePositiveId(creatorPrincipalId, "creatorPrincipalId");
            Objects.requireNonNull(authenticationMethod, "authenticationMethod must not be null");
            lastMessageSequence =
                    AgentContracts.requireNonNegative(lastMessageSequence, "lastMessageSequence");
            createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
            versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
            Objects.requireNonNull(
                    inputMessageClassification, "inputMessageClassification must not be null");
            messageRetention = requirePositiveDuration(messageRetention, "messageRetention");
            runDeadline = requirePositiveDuration(runDeadline, "runDeadline");
        }
    }

    public record MessagePage(List<MessageSummary> items, Long nextBeforeSequenceExclusive) {
        public MessagePage {
            items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
            if (nextBeforeSequenceExclusive != null) {
                nextBeforeSequenceExclusive =
                        AgentContracts.requirePositiveId(
                                nextBeforeSequenceExclusive, "nextBeforeSequenceExclusive");
            }
        }
    }

    public record MessageSummary(
            Long messageId,
            Long threadId,
            Long runId,
            int messageSequence,
            AgentMessageRole role,
            AgentDataClassification dataClassification,
            String safeSummary,
            boolean contentAvailable,
            Instant retentionExpiresAt,
            Instant redactedAt,
            PrincipalType createdByType,
            Long createdById,
            Instant createdAt) {
        public MessageSummary {
            messageId = AgentContracts.requirePositiveId(messageId, "messageId");
            threadId = AgentContracts.requirePositiveId(threadId, "threadId");
            if (runId != null) {
                runId = AgentContracts.requirePositiveId(runId, "runId");
            }
            messageSequence = AgentContracts.requirePositive(messageSequence, "messageSequence");
            Objects.requireNonNull(role, "role must not be null");
            Objects.requireNonNull(dataClassification, "dataClassification must not be null");
            safeSummary = AgentContracts.requireNonBlank(safeSummary, "safeSummary");
            retentionExpiresAt =
                    AgentContracts.requireInstant(retentionExpiresAt, "retentionExpiresAt");
            if (redactedAt != null) {
                redactedAt = AgentContracts.requireInstant(redactedAt, "redactedAt");
            }
            Objects.requireNonNull(createdByType, "createdByType must not be null");
            createdById =
                    io.saasforge.agent.core.thread.AgentMessage.requireCreatorId(
                            createdByType, role, runId, createdById);
            createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        }
    }

    public record MessageDetail(
            Long messageId,
            Long threadId,
            Long runId,
            int messageSequence,
            AgentMessageRole role,
            AgentDataClassification dataClassification,
            String safeSummary,
            JsonNode content,
            Instant retentionExpiresAt,
            PrincipalType createdByType,
            Long createdById,
            Instant createdAt) {
        public MessageDetail {
            messageId = AgentContracts.requirePositiveId(messageId, "messageId");
            threadId = AgentContracts.requirePositiveId(threadId, "threadId");
            if (runId != null) {
                runId = AgentContracts.requirePositiveId(runId, "runId");
            }
            messageSequence = AgentContracts.requirePositive(messageSequence, "messageSequence");
            Objects.requireNonNull(role, "role must not be null");
            Objects.requireNonNull(dataClassification, "dataClassification must not be null");
            safeSummary = AgentContracts.requireNonBlank(safeSummary, "safeSummary");
            content = Objects.requireNonNull(content, "content must not be null").deepCopy();
            retentionExpiresAt =
                    AgentContracts.requireInstant(retentionExpiresAt, "retentionExpiresAt");
            Objects.requireNonNull(createdByType, "createdByType must not be null");
            createdById =
                    io.saasforge.agent.core.thread.AgentMessage.requireCreatorId(
                            createdByType, role, runId, createdById);
            createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        }

        @Override
        public JsonNode content() {
            return content.deepCopy();
        }
    }

    public record RunPage(List<RunSummary> items, Long nextRunId) {
        public RunPage {
            items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
            if (nextRunId != null) {
                nextRunId = AgentContracts.requirePositiveId(nextRunId, "nextRunId");
            }
        }
    }

    public record RunSummary(
            Long runId,
            Long threadId,
            Long agentReleaseId,
            Long inputMessageId,
            Long asyncJobId,
            AgentRunStatus status,
            Long currentStepId,
            boolean approvalNeeded,
            long lastEventSequence,
            Long finalMessageId,
            String safeErrorCode,
            Instant createdAt,
            Instant deadlineAt,
            Instant startedAt,
            Instant terminalAt,
            String traceId,
            long versionNo) {
        public RunSummary {
            runId = AgentContracts.requirePositiveId(runId, "runId");
            threadId = AgentContracts.requirePositiveId(threadId, "threadId");
            agentReleaseId = AgentContracts.requirePositiveId(agentReleaseId, "agentReleaseId");
            inputMessageId = AgentContracts.requirePositiveId(inputMessageId, "inputMessageId");
            asyncJobId = AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
            Objects.requireNonNull(status, "status must not be null");
            if (currentStepId != null) {
                currentStepId = AgentContracts.requirePositiveId(currentStepId, "currentStepId");
            }
            lastEventSequence =
                    AgentContracts.requireNonNegative(lastEventSequence, "lastEventSequence");
            if (finalMessageId != null) {
                finalMessageId = AgentContracts.requirePositiveId(finalMessageId, "finalMessageId");
            }
            if (safeErrorCode != null) {
                safeErrorCode = AgentContracts.requireNonBlank(safeErrorCode, "safeErrorCode");
            }
            createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
            deadlineAt = AgentContracts.requireInstant(deadlineAt, "deadlineAt");
            if (startedAt != null) {
                startedAt = AgentContracts.requireInstant(startedAt, "startedAt");
            }
            if (terminalAt != null) {
                terminalAt = AgentContracts.requireInstant(terminalAt, "terminalAt");
            }
            traceId = AgentContracts.requireNonBlank(traceId, "traceId");
            versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        }
    }

    public record RunDetail(
            RunSummary run, List<StepView> steps, List<ToolCallView> toolCalls, ResultView result) {
        public RunDetail {
            Objects.requireNonNull(run, "run must not be null");
            steps = List.copyOf(Objects.requireNonNull(steps, "steps must not be null"));
            toolCalls =
                    List.copyOf(Objects.requireNonNull(toolCalls, "toolCalls must not be null"));
        }
    }

    public record StepView(
            Long stepId,
            Long runId,
            int stepNo,
            AgentRunStepType type,
            AgentRunStepStatus status,
            String safeErrorCode,
            Instant createdAt,
            Instant startedAt,
            Instant terminalAt,
            long versionNo) {
        public StepView {
            stepId = AgentContracts.requirePositiveId(stepId, "stepId");
            runId = AgentContracts.requirePositiveId(runId, "runId");
            stepNo = AgentContracts.requirePositive(stepNo, "stepNo");
            Objects.requireNonNull(type, "type must not be null");
            Objects.requireNonNull(status, "status must not be null");
            if (safeErrorCode != null) {
                safeErrorCode = AgentContracts.requireNonBlank(safeErrorCode, "safeErrorCode");
            }
            createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
            if (startedAt != null) {
                startedAt = AgentContracts.requireInstant(startedAt, "startedAt");
            }
            if (terminalAt != null) {
                terminalAt = AgentContracts.requireInstant(terminalAt, "terminalAt");
            }
            versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        }
    }

    public record ToolCallView(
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
            long versionNo) {
        public ToolCallView {
            toolCallId = AgentContracts.requirePositiveId(toolCallId, "toolCallId");
            runId = AgentContracts.requirePositiveId(runId, "runId");
            stepId = AgentContracts.requirePositiveId(stepId, "stepId");
            capabilityVersionId =
                    AgentContracts.requirePositiveId(capabilityVersionId, "capabilityVersionId");
            capabilityCode = AgentContracts.requireNonBlank(capabilityCode, "capabilityCode");
            capabilityVersion =
                    AgentContracts.requirePositive(capabilityVersion, "capabilityVersion");
            Objects.requireNonNull(riskLevel, "riskLevel must not be null");
            Objects.requireNonNull(minimumApprovalMode, "minimumApprovalMode must not be null");
            Objects.requireNonNull(status, "status must not be null");
            if (approvalId != null) {
                approvalId = AgentContracts.requirePositiveId(approvalId, "approvalId");
            }
            if (safeErrorCode != null) {
                safeErrorCode = AgentContracts.requireNonBlank(safeErrorCode, "safeErrorCode");
            }
            createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
            if (startedAt != null) {
                startedAt = AgentContracts.requireInstant(startedAt, "startedAt");
            }
            if (terminalAt != null) {
                terminalAt = AgentContracts.requireInstant(terminalAt, "terminalAt");
            }
            versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        }
    }

    public record ResultView(
            Long resultId,
            Long runId,
            Long finalMessageId,
            Long modelObservationId,
            long stateRevision,
            String finalDigest,
            Instant acceptedAt) {
        public ResultView {
            AgentContracts.requirePositiveId(resultId, "resultId");
            AgentContracts.requirePositiveId(runId, "runId");
            AgentContracts.requirePositiveId(finalMessageId, "finalMessageId");
            AgentContracts.requirePositiveId(modelObservationId, "modelObservationId");
            AgentContracts.requirePositive(stateRevision, "stateRevision");
            finalDigest = AgentContracts.requireLowercaseHex64(finalDigest, "finalDigest");
            Objects.requireNonNull(acceptedAt);
        }
    }

    public record EventPage(List<EventView> items, Long nextAfterSequence) {
        public EventPage {
            items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
            if (nextAfterSequence != null) {
                nextAfterSequence =
                        AgentContracts.requirePositiveId(nextAfterSequence, "nextAfterSequence");
            }
        }
    }

    public record EventView(
            Long eventId,
            Long runId,
            Long sequence,
            String eventType,
            JsonNode safePayload,
            Instant createdAt) {
        public EventView {
            eventId = AgentContracts.requirePositiveId(eventId, "eventId");
            runId = AgentContracts.requirePositiveId(runId, "runId");
            sequence = AgentContracts.requirePositiveId(sequence, "sequence");
            eventType = AgentContracts.requireNonBlank(eventType, "eventType");
            safePayload =
                    Objects.requireNonNull(safePayload, "safePayload must not be null").deepCopy();
            createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        }

        @Override
        public JsonNode safePayload() {
            return safePayload.deepCopy();
        }
    }

    private static Duration requirePositiveDuration(Duration value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }
}
