package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunEvent;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentRunStep;
import io.saasforge.agent.core.run.AgentRunStepStatus;
import io.saasforge.agent.core.run.AgentRunStepType;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.core.thread.AgentMessage;
import io.saasforge.agent.core.thread.AgentMessageRole;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;

public final class AgentRuntimeEntityConverter {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final String EMPTY_OBJECT = "{}";

    public AgentThreadEntity toThreadEntity(AgentThread thread) {
        AgentThread aggregate = Objects.requireNonNull(thread, "thread must not be null");
        AgentThreadEntity entity = new AgentThreadEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.agentDefinitionId = aggregate.agentDefinitionId();
        entity.agentReleaseId = aggregate.agentReleaseId();
        entity.executionPurpose = aggregate.executionPurpose().name();
        entity.createdByType = aggregate.creatorPrincipalType().name();
        entity.createdById = aggregate.creatorPrincipalId();
        entity.authenticationMethod = aggregate.authenticationMethod().name();
        entity.idempotencyKey = aggregate.idempotencyKey();
        entity.requestHash = aggregate.requestHash();
        entity.lastMessageSequence = aggregate.lastMessageSequence();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = aggregate.createdAt();
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public AgentThread toThread(AgentThreadEntity entity) {
        AgentThreadEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentThread(
                row.id,
                scope(row.tenantId, row.sourceAppId),
                row.agentDefinitionId,
                row.agentReleaseId,
                AgentExecutionPurpose.valueOf(row.executionPurpose),
                PrincipalType.valueOf(row.createdByType),
                row.createdById,
                AuthenticationMethod.valueOf(row.authenticationMethod),
                row.idempotencyKey,
                row.requestHash,
                row.lastMessageSequence,
                row.createdAt,
                row.versionNo);
    }

    public AgentMessageEntity toMessageEntity(AgentMessage message) {
        AgentMessage aggregate = Objects.requireNonNull(message, "message must not be null");
        AgentMessageEntity entity = new AgentMessageEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.threadId = aggregate.threadId();
        entity.runId = aggregate.runId();
        entity.sequenceNo = aggregate.messageSequence();
        entity.role = aggregate.role().name();
        applyStoredPayload(entity, aggregate.storedContent(), aggregate.retentionExpiresAt());
        entity.dataClassification = aggregate.dataClassification().name();
        entity.safeSummary = aggregate.safeSummary();
        entity.createdByType = aggregate.createdByType().name();
        entity.createdById = aggregate.createdById();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt =
                aggregate.redactedAt() == null ? aggregate.createdAt() : aggregate.redactedAt();
        return entity;
    }

    public AgentMessage toMessage(AgentMessageEntity entity) {
        AgentMessageEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return AgentMessage.create(
                row.id,
                scope(row.tenantId, row.sourceAppId),
                row.threadId,
                row.runId,
                row.sequenceNo,
                AgentMessageRole.valueOf(row.role),
                AgentDataClassification.valueOf(row.dataClassification),
                storedMessagePayload(row),
                new AgentPayloadDigest(row.contentDigest),
                row.safeSummary,
                row.contentRetentionExpiresAt,
                PrincipalType.valueOf(row.createdByType),
                row.createdById,
                row.createdAt);
    }

    public AgentRunEntity toRunEntity(AgentRun run) {
        AgentRun aggregate = Objects.requireNonNull(run, "run must not be null");
        AgentRunIdentitySnapshot identity = aggregate.identitySnapshot();
        AgentRunEntity entity = new AgentRunEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.threadId = aggregate.threadId();
        entity.agentReleaseId = aggregate.agentReleaseId();
        entity.executionPurpose = aggregate.executionPurpose().name();
        entity.inputMessageId = aggregate.inputMessageId();
        entity.finalMessageId = null;
        entity.asyncJobId = aggregate.asyncJobId();
        entity.idempotencyKey = aggregate.idempotencyKey();
        entity.requestHash = aggregate.requestHash();
        entity.status = aggregate.status().name();
        entity.appCode = identity.appCode();
        entity.appName = identity.appName();
        entity.appVersion = identity.appVersion();
        entity.principalType = identity.principalType().name();
        entity.principalId = identity.principalId();
        entity.authenticationMethod = identity.authenticationMethod().name();
        entity.sessionId = identity.sessionId().toString();
        entity.traceId = identity.traceId();
        entity.roleDigest = identity.roleDigest();
        entity.permissionDigest = identity.permissionDigest();
        entity.dataScopeDigest = identity.dataScopeDigest();
        entity.orgContextDigest = identity.orgContextDigest();
        entity.deadlineAt = aggregate.deadlineAt();
        entity.lastEventSequence = aggregate.lastEventSequence();
        entity.queuedAt = aggregate.createdAt();
        entity.startedAt = aggregate.startedAt();
        entity.waitingAt =
                aggregate.status() == AgentRunStatus.WAITING_APPROVAL
                        ? nonNullActionAt(aggregate.startedAt(), aggregate.createdAt())
                        : null;
        entity.cancelRequestedAt =
                aggregate.status() == AgentRunStatus.CANCEL_REQUESTED
                        ? nonNullActionAt(aggregate.startedAt(), aggregate.createdAt())
                        : null;
        entity.terminalAt = aggregate.terminalAt();
        entity.terminalActorId = aggregate.terminalActorId();
        entity.terminalReasonCode = aggregate.terminalReasonCode();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = lastRunActionAt(aggregate);
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public AgentRun toRun(AgentRunEntity entity) {
        AgentRunEntity row = Objects.requireNonNull(entity, "entity must not be null");
        AgentRuntimeScope scope = scope(row.tenantId, row.sourceAppId);
        return AgentRun.rehydrate(
                row.id,
                scope,
                row.threadId,
                row.agentReleaseId,
                row.inputMessageId,
                row.asyncJobId,
                row.idempotencyKey,
                row.requestHash,
                AgentRunStatus.valueOf(row.status),
                new AgentRunIdentitySnapshot(
                        row.sourceAppId,
                        row.appCode,
                        row.appName,
                        row.appVersion,
                        row.tenantId,
                        PrincipalType.valueOf(row.principalType),
                        row.principalId,
                        AuthenticationMethod.valueOf(row.authenticationMethod),
                        Long.valueOf(row.sessionId),
                        row.traceId,
                        row.roleDigest,
                        row.permissionDigest,
                        row.dataScopeDigest,
                        row.orgContextDigest),
                row.createdAt,
                row.deadlineAt,
                row.startedAt,
                row.terminalAt,
                row.terminalActorId,
                row.terminalReasonCode,
                row.lastEventSequence,
                row.versionNo,
                AgentExecutionPurpose.valueOf(row.executionPurpose));
    }

    public AgentRunStepEntity toRunStepEntity(AgentRunStep step) {
        AgentRunStep aggregate = Objects.requireNonNull(step, "step must not be null");
        AgentRunStepEntity entity = new AgentRunStepEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.runId = aggregate.runId();
        entity.stepNo = aggregate.stepNo();
        entity.stepType = aggregate.type().name();
        entity.status = aggregate.status().name();
        entity.idempotencyKey = aggregate.idempotencyKey();
        entity.inputRef = null;
        entity.inputDigest = null;
        entity.outputRef = null;
        entity.outputDigest = null;
        entity.safeSummary = null;
        entity.startedAt = aggregate.startedAt();
        entity.finishedAt = aggregate.terminalAt();
        entity.terminalReasonCode = aggregate.terminalReasonCode();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = lastStepActionAt(aggregate);
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public AgentRunStep toRunStep(AgentRunStepEntity entity) {
        AgentRunStepEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return AgentRunStep.rehydrate(
                row.id,
                scope(row.tenantId, row.sourceAppId),
                row.runId,
                row.stepNo,
                AgentRunStepType.valueOf(row.stepType),
                AgentRunStepStatus.valueOf(row.status),
                row.idempotencyKey,
                row.createdAt,
                row.startedAt,
                row.finishedAt,
                row.terminalReasonCode,
                row.versionNo);
    }

    public AgentToolCallEntity toToolCallEntity(AgentToolCall toolCall) {
        AgentToolCall aggregate = Objects.requireNonNull(toolCall, "toolCall must not be null");
        AgentToolCallEntity entity = new AgentToolCallEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.runId = aggregate.runId();
        entity.sdkToolCallId = aggregate.sdkToolCallId();
        entity.runStepId = aggregate.stepId();
        entity.capabilityVersionId = aggregate.capabilityVersionId();
        entity.capabilityCode = aggregate.capabilityRef().capabilityCode();
        entity.capabilityVersion = aggregate.capabilityRef().capabilityVersion();
        applyArguments(
                entity, aggregate.storedArguments(), aggregate.argumentsRetentionExpiresAt());
        applyResult(entity, aggregate.storedResult(), aggregate.resultRetentionExpiresAt());
        entity.attemptOutputDigest =
                aggregate.attemptOutputFingerprint() == null
                        ? null
                        : aggregate.attemptOutputFingerprint().digest();
        entity.attemptOutputErrorCode = aggregate.safeErrorCode();
        entity.safeResultSummary = null;
        entity.resourceType = null;
        entity.resourceId = null;
        entity.resourceVersion = null;
        entity.resourceDigest = null;
        entity.preconditionDigest = null;
        entity.riskLevel = aggregate.riskLevel().name();
        entity.minimumApprovalMode = aggregate.minimumApprovalMode().name();
        entity.approvalId = aggregate.approvalId();
        entity.idempotencyKey = aggregate.idempotencyKey();
        entity.externalReceiptRef = aggregate.executionReceipt();
        entity.status = aggregate.status().name();
        entity.startedAt = aggregate.startedAt();
        entity.finishedAt = aggregate.terminalAt();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = lastToolActionAt(aggregate);
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public AgentToolCall toToolCall(AgentToolCallEntity entity) {
        AgentToolCallEntity row = Objects.requireNonNull(entity, "entity must not be null");
        AgentPayloadDigest attemptOutputFingerprint =
                row.attemptOutputDigest == null
                        ? null
                        : new AgentPayloadDigest(row.attemptOutputDigest);
        AgentPayloadDigest resultFingerprint =
                row.resultDigest == null
                        ? null
                        : new AgentPayloadDigest(row.resultDigest);
        return AgentToolCall.rehydrate(
                        row.id,
                        scope(row.tenantId, row.sourceAppId),
                        row.runId,
                        row.runStepId,
                        row.capabilityVersionId,
                        AgentCapabilityRef.of(row.capabilityCode, row.capabilityVersion),
                        storedArgumentsPayload(row),
                        row.argumentsRetentionExpiresAt,
                        new AgentPayloadDigest(row.argumentsDigest),
                        AgentCapabilityRiskLevel.valueOf(row.riskLevel),
                        AgentApprovalMode.valueOf(row.minimumApprovalMode),
                        row.idempotencyKey,
                        AgentToolCallStatus.valueOf(row.status),
                        row.approvalId,
                        row.externalReceiptRef,
                        storedResultPayload(row),
                        row.resultRetentionExpiresAt,
                        resultFingerprint,
                        attemptOutputFingerprint,
                        row.attemptOutputErrorCode,
                        row.createdAt,
                        row.startedAt,
                        row.finishedAt,
                        row.versionNo)
                .withSdkToolCallId(row.sdkToolCallId);
    }

    public AgentRunEventEntity toRunEventEntity(AgentRunEvent event) {
        AgentRunEvent aggregate = Objects.requireNonNull(event, "event must not be null");
        AgentRunEventEntity entity = new AgentRunEventEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.runId = aggregate.runId();
        entity.sequenceNo = aggregate.sequence();
        entity.eventType = aggregate.eventType();
        entity.runStepId = null;
        entity.toolCallId = null;
        entity.approvalId = null;
        entity.safePayload = json(aggregate.safePayload());
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = aggregate.createdAt();
        return entity;
    }

    public AgentRunEvent toRunEvent(AgentRunEventEntity entity) {
        AgentRunEventEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentRunEvent(
                row.id,
                scope(row.tenantId, row.sourceAppId),
                row.runId,
                row.sequenceNo,
                row.eventType,
                row.safePayload == null
                        ? OBJECT_MAPPER.createObjectNode()
                        : readJson(row.safePayload, "safePayload"),
                row.createdAt);
    }

    AgentRunWakeCandidateRow toWakeCandidateRow(AgentRunEntity ignored) {
        throw new UnsupportedOperationException("wake candidate rows are mapped by MyBatis");
    }

    private static void applyScope(AgentThreadEntity entity, AgentRuntimeScope scope) {
        entity.tenantId = scope.tenantId();
        entity.sourceAppId = scope.sourceAppId();
    }

    private static void applyScope(AgentMessageEntity entity, AgentRuntimeScope scope) {
        entity.tenantId = scope.tenantId();
        entity.sourceAppId = scope.sourceAppId();
    }

    private static void applyScope(AgentRunEntity entity, AgentRuntimeScope scope) {
        entity.tenantId = scope.tenantId();
        entity.sourceAppId = scope.sourceAppId();
    }

    private static void applyScope(AgentRunStepEntity entity, AgentRuntimeScope scope) {
        entity.tenantId = scope.tenantId();
        entity.sourceAppId = scope.sourceAppId();
    }

    private static void applyScope(AgentToolCallEntity entity, AgentRuntimeScope scope) {
        entity.tenantId = scope.tenantId();
        entity.sourceAppId = scope.sourceAppId();
    }

    private static void applyScope(AgentRunEventEntity entity, AgentRuntimeScope scope) {
        entity.tenantId = scope.tenantId();
        entity.sourceAppId = scope.sourceAppId();
    }

    private static AgentRuntimeScope scope(Long tenantId, Long sourceAppId) {
        return new AgentRuntimeScope(tenantId, sourceAppId);
    }

    private static void applyStoredPayload(
            AgentMessageEntity entity, AgentStoredPayload payload, Instant retentionExpiresAt) {
        entity.contentDigest = payload.digest();
        entity.contentRetentionExpiresAt = retentionExpiresAt;
        entity.contentRedactedAt = payload.redactedAt();
        entity.contentPayload = payload.isRedacted() ? null : payload.payload();
    }

    private static void applyArguments(
            AgentToolCallEntity entity, AgentStoredPayload payload, Instant retentionExpiresAt) {
        entity.argumentsDigest = payload.digest();
        entity.argumentsRetentionExpiresAt = retentionExpiresAt;
        entity.argumentsRedactedAt = payload.redactedAt();
        entity.argumentsPayload = payload.isRedacted() ? null : payload.payload();
    }

    private static void applyResult(
            AgentToolCallEntity entity, AgentStoredPayload payload, Instant retentionExpiresAt) {
        if (payload == null) {
            entity.resultPayload = null;
            entity.resultDigest = null;
            entity.resultRetentionExpiresAt = null;
            entity.resultRedactedAt = null;
            return;
        }
        entity.resultDigest = payload.digest();
        entity.resultRetentionExpiresAt = retentionExpiresAt;
        entity.resultRedactedAt = payload.redactedAt();
        entity.resultPayload = payload.isRedacted() ? null : payload.payload();
    }

    private static AgentStoredPayload storedMessagePayload(AgentMessageEntity row) {
        if (row.contentRedactedAt != null) {
            return AgentStoredPayload.redacted(row.contentDigest, row.contentRedactedAt);
        }
        return new AgentStoredPayload(row.contentPayload, row.contentDigest);
    }

    private static AgentStoredPayload storedArgumentsPayload(AgentToolCallEntity row) {
        if (row.argumentsRedactedAt != null) {
            return AgentStoredPayload.redacted(row.argumentsDigest, row.argumentsRedactedAt);
        }
        return new AgentStoredPayload(row.argumentsPayload, row.argumentsDigest);
    }

    private static AgentStoredPayload storedResultPayload(AgentToolCallEntity row) {
        if (row.resultDigest == null) {
            return null;
        }
        if (row.resultRedactedAt != null) {
            return AgentStoredPayload.redacted(row.resultDigest, row.resultRedactedAt);
        }
        return new AgentStoredPayload(row.resultPayload, row.resultDigest);
    }

    private static Instant lastRunActionAt(AgentRun run) {
        if (run.terminalAt() != null) {
            return run.terminalAt();
        }
        if (run.startedAt() != null) {
            return run.startedAt();
        }
        return run.createdAt();
    }

    private static Instant nonNullActionAt(Instant actionAt, Instant fallback) {
        return actionAt == null ? fallback : actionAt;
    }

    private static Instant lastStepActionAt(AgentRunStep step) {
        if (step.terminalAt() != null) {
            return step.terminalAt();
        }
        if (step.startedAt() != null) {
            return step.startedAt();
        }
        return step.createdAt();
    }

    private static Instant lastToolActionAt(AgentToolCall toolCall) {
        if (toolCall.terminalAt() != null) {
            return toolCall.terminalAt();
        }
        if (toolCall.startedAt() != null) {
            return toolCall.startedAt();
        }
        return toolCall.createdAt();
    }

    private static String json(JsonNode node) {
        return AgentCanonicalJson.canonicalString(
                Objects.requireNonNull(node, "node must not be null"));
    }

    private static JsonNode readJson(String json, String field) {
        try {
            return OBJECT_MAPPER.readTree(
                    Objects.requireNonNull(json, field + " must not be null"));
        } catch (JacksonException ex) {
            throw new IllegalArgumentException(field + " must be valid JSON", ex);
        }
    }
}
