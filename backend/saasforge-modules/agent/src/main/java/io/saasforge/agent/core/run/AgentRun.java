package io.saasforge.agent.core.run;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

public final class AgentRun {

    private final Long id;
    private final AgentRuntimeScope scope;
    private final Long threadId;
    private final Long agentReleaseId;
    private final AgentExecutionPurpose executionPurpose;
    private final Long inputMessageId;
    private final Long asyncJobId;
    private final String idempotencyKey;
    private final String requestHash;
    private final AgentRunStatus status;
    private final AgentRunIdentitySnapshot identitySnapshot;
    private final Instant createdAt;
    private final Instant deadlineAt;
    private final Instant startedAt;
    private final Instant terminalAt;
    private final Long terminalActorId;
    private final String terminalReasonCode;
    private final long lastEventSequence;
    private final long versionNo;

    private AgentRun(
            Long id,
            AgentRuntimeScope scope,
            Long threadId,
            Long agentReleaseId,
            AgentExecutionPurpose executionPurpose,
            Long inputMessageId,
            Long asyncJobId,
            String idempotencyKey,
            String requestHash,
            AgentRunStatus status,
            AgentRunIdentitySnapshot identitySnapshot,
            Instant createdAt,
            Instant deadlineAt,
            Instant startedAt,
            Instant terminalAt,
            Long terminalActorId,
            String terminalReasonCode,
            long lastEventSequence,
            long versionNo) {
        this.id = AgentContracts.requirePositiveId(id, "id");
        this.scope = Objects.requireNonNull(scope, "scope must not be null");
        this.threadId = AgentContracts.requirePositiveId(threadId, "threadId");
        this.agentReleaseId = AgentContracts.requirePositiveId(agentReleaseId, "agentReleaseId");
        this.executionPurpose =
                Objects.requireNonNull(executionPurpose, "executionPurpose must not be null");
        this.inputMessageId = AgentContracts.requirePositiveId(inputMessageId, "inputMessageId");
        this.asyncJobId = AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
        this.idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        this.requestHash = AgentContracts.requireNonBlank(requestHash, "requestHash");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.identitySnapshot =
                Objects.requireNonNull(identitySnapshot, "identitySnapshot must not be null");
        this.identitySnapshot.validateScope(scope);
        this.createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        this.deadlineAt = AgentContracts.requireInstant(deadlineAt, "deadlineAt");
        if (!deadlineAt.isAfter(createdAt)) {
            throw new IllegalArgumentException("deadlineAt must be after createdAt");
        }
        this.startedAt =
                startedAt == null ? null : AgentContracts.requireInstant(startedAt, "startedAt");
        this.terminalAt =
                terminalAt == null ? null : AgentContracts.requireInstant(terminalAt, "terminalAt");
        this.terminalActorId =
                terminalActorId == null
                        ? null
                        : AgentContracts.requirePositiveId(terminalActorId, "terminalActorId");
        this.terminalReasonCode =
                terminalReasonCode == null
                        ? null
                        : AgentContracts.requireNonBlank(terminalReasonCode, "terminalReasonCode");
        this.lastEventSequence =
                AgentContracts.requireNonNegative(lastEventSequence, "lastEventSequence");
        this.versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        validateStatusAuditFields();
    }

    public static AgentRun queue(
            Long id,
            AgentRuntimeScope scope,
            Long threadId,
            Long agentReleaseId,
            Long inputMessageId,
            Long asyncJobId,
            String idempotencyKey,
            String requestHash,
            AgentRunIdentitySnapshot identitySnapshot,
            Instant createdAt,
            Instant deadlineAt) {
        return queue(
                id,
                scope,
                threadId,
                agentReleaseId,
                inputMessageId,
                asyncJobId,
                idempotencyKey,
                requestHash,
                identitySnapshot,
                createdAt,
                deadlineAt,
                AgentExecutionPurpose.PRODUCTION);
    }

    public static AgentRun queue(
            Long id,
            AgentRuntimeScope scope,
            Long threadId,
            Long agentReleaseId,
            Long inputMessageId,
            Long asyncJobId,
            String idempotencyKey,
            String requestHash,
            AgentRunIdentitySnapshot identitySnapshot,
            Instant createdAt,
            Instant deadlineAt,
            AgentExecutionPurpose executionPurpose) {
        return new AgentRun(
                id,
                scope,
                threadId,
                agentReleaseId,
                executionPurpose,
                inputMessageId,
                asyncJobId,
                idempotencyKey,
                requestHash,
                AgentRunStatus.QUEUED,
                identitySnapshot,
                createdAt,
                deadlineAt,
                null,
                null,
                null,
                null,
                0L,
                0L);
    }

    public static AgentRun rehydrate(
            Long id,
            AgentRuntimeScope scope,
            Long threadId,
            Long agentReleaseId,
            Long inputMessageId,
            Long asyncJobId,
            String idempotencyKey,
            String requestHash,
            AgentRunStatus status,
            AgentRunIdentitySnapshot identitySnapshot,
            Instant createdAt,
            Instant deadlineAt,
            Instant startedAt,
            Instant terminalAt,
            Long terminalActorId,
            String terminalReasonCode,
            long lastEventSequence,
            long versionNo) {
        return rehydrate(
                id,
                scope,
                threadId,
                agentReleaseId,
                inputMessageId,
                asyncJobId,
                idempotencyKey,
                requestHash,
                status,
                identitySnapshot,
                createdAt,
                deadlineAt,
                startedAt,
                terminalAt,
                terminalActorId,
                terminalReasonCode,
                lastEventSequence,
                versionNo,
                AgentExecutionPurpose.PRODUCTION);
    }

    public static AgentRun rehydrate(
            Long id,
            AgentRuntimeScope scope,
            Long threadId,
            Long agentReleaseId,
            Long inputMessageId,
            Long asyncJobId,
            String idempotencyKey,
            String requestHash,
            AgentRunStatus status,
            AgentRunIdentitySnapshot identitySnapshot,
            Instant createdAt,
            Instant deadlineAt,
            Instant startedAt,
            Instant terminalAt,
            Long terminalActorId,
            String terminalReasonCode,
            long lastEventSequence,
            long versionNo,
            AgentExecutionPurpose executionPurpose) {
        return new AgentRun(
                id,
                scope,
                threadId,
                agentReleaseId,
                executionPurpose,
                inputMessageId,
                asyncJobId,
                idempotencyKey,
                requestHash,
                status,
                identitySnapshot,
                createdAt,
                deadlineAt,
                startedAt,
                terminalAt,
                terminalActorId,
                terminalReasonCode,
                lastEventSequence,
                versionNo);
    }

    public AgentRun start(Long actorId, Instant now) {
        AgentContracts.requirePositiveId(actorId, "actorId");
        return start(now);
    }

    public AgentRun start(Instant now) {
        ensureStatus(AgentRunStatus.QUEUED, "start");
        return copy(
                AgentRunStatus.RUNNING,
                AgentContracts.requireInstant(now, "now"),
                null,
                null,
                null,
                lastEventSequence);
    }

    public AgentRun waitForApproval(Instant now) {
        ensureStatus(AgentRunStatus.RUNNING, "wait for approval");
        AgentContracts.requireInstant(now, "now");
        return copy(
                AgentRunStatus.WAITING_APPROVAL, startedAt, null, null, null, lastEventSequence);
    }

    public AgentRun resumeAfterApproval(Instant now) {
        ensureStatus(AgentRunStatus.WAITING_APPROVAL, "resume after approval");
        AgentContracts.requireInstant(now, "now");
        return copy(AgentRunStatus.RUNNING, startedAt, null, null, null, lastEventSequence);
    }

    public AgentRun requestCancel(Instant now) {
        ensureNotTerminal("request cancel");
        AgentContracts.requireInstant(now, "now");
        return copy(
                AgentRunStatus.CANCEL_REQUESTED, startedAt, null, null, null, lastEventSequence);
    }

    public AgentRun cancel(Long actorId, Instant now) {
        return cancel(actorId, "AGENT_RUN_CANCELLED", now);
    }

    public AgentRun cancel(Long actorId, String reasonCode, Instant now) {
        ensureNotTerminal("cancel");
        return terminal(AgentRunStatus.CANCELLED, actorId, reasonCode, now);
    }

    public AgentRun succeed(Long actorId, Instant now) {
        ensureRunningOrWaiting("succeed");
        return terminal(AgentRunStatus.SUCCEEDED, actorId, "AGENT_RUN_SUCCEEDED", now);
    }

    public AgentRun fail(String reasonCode, Instant now) {
        ensureNotTerminal("fail");
        return terminal(AgentRunStatus.FAILED, null, reasonCode, now);
    }

    public AgentRun expire(Instant now) {
        return expire("AGENT_RUN_EXPIRED", now);
    }

    public AgentRun expire(String reasonCode, Instant now) {
        ensureNotTerminal("expire");
        return terminal(AgentRunStatus.EXPIRED, null, reasonCode, now);
    }

    public AgentRun withLastEventSequence(long eventSequence) {
        if (eventSequence <= lastEventSequence) {
            throw new IllegalArgumentException("eventSequence must advance");
        }
        return copy(
                status, startedAt, terminalAt, terminalActorId, terminalReasonCode, eventSequence);
    }

    private AgentRun terminal(
            AgentRunStatus nextStatus, Long actorId, String reasonCode, Instant now) {
        return copy(
                nextStatus,
                startedAt,
                AgentContracts.requireInstant(now, "now"),
                actorId == null ? null : AgentContracts.requirePositiveId(actorId, "actorId"),
                AgentContracts.requireNonBlank(reasonCode, "reasonCode"),
                lastEventSequence);
    }

    private AgentRun copy(
            AgentRunStatus nextStatus,
            Instant nextStartedAt,
            Instant nextTerminalAt,
            Long nextTerminalActorId,
            String nextTerminalReasonCode,
            long nextLastEventSequence) {
        return new AgentRun(
                id,
                scope,
                threadId,
                agentReleaseId,
                executionPurpose,
                inputMessageId,
                asyncJobId,
                idempotencyKey,
                requestHash,
                nextStatus,
                identitySnapshot,
                createdAt,
                deadlineAt,
                nextStartedAt,
                nextTerminalAt,
                nextTerminalActorId,
                nextTerminalReasonCode,
                nextLastEventSequence,
                versionNo + 1L);
    }

    private void ensureStatus(AgentRunStatus expected, String action) {
        if (status != expected) {
            throw new IllegalStateException("cannot " + action + " agent run from " + status);
        }
    }

    private void ensureNotTerminal(String action) {
        if (isTerminal()) {
            throw new IllegalStateException("cannot " + action + " terminal agent run");
        }
    }

    private void ensureRunningOrWaiting(String action) {
        if (status != AgentRunStatus.RUNNING && status != AgentRunStatus.WAITING_APPROVAL) {
            throw new IllegalStateException("cannot " + action + " agent run from " + status);
        }
    }

    private boolean isTerminal() {
        return status == AgentRunStatus.CANCELLED
                || status == AgentRunStatus.SUCCEEDED
                || status == AgentRunStatus.FAILED
                || status == AgentRunStatus.EXPIRED;
    }

    private void validateStatusAuditFields() {
        if (isTerminal() && terminalAt == null) {
            throw new IllegalArgumentException("terminal run requires terminalAt");
        }
        if (!isTerminal()
                && (terminalAt != null || terminalReasonCode != null || terminalActorId != null)) {
            throw new IllegalArgumentException(
                    "non-terminal run must not contain terminal audit fields");
        }
    }

    public Long id() {
        return id;
    }

    public AgentRuntimeScope scope() {
        return scope;
    }

    public Long threadId() {
        return threadId;
    }

    public Long agentReleaseId() {
        return agentReleaseId;
    }

    public AgentExecutionPurpose executionPurpose() {
        return executionPurpose;
    }

    public Long inputMessageId() {
        return inputMessageId;
    }

    public Long asyncJobId() {
        return asyncJobId;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public String requestHash() {
        return requestHash;
    }

    public AgentRunStatus status() {
        return status;
    }

    public AgentRunIdentitySnapshot identitySnapshot() {
        return identitySnapshot;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant deadlineAt() {
        return deadlineAt;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public Instant terminalAt() {
        return terminalAt;
    }

    public Long terminalActorId() {
        return terminalActorId;
    }

    public String terminalReasonCode() {
        return terminalReasonCode;
    }

    public long lastEventSequence() {
        return lastEventSequence;
    }

    public long versionNo() {
        return versionNo;
    }
}
