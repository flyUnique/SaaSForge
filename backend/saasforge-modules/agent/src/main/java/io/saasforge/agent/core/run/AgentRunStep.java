package io.saasforge.agent.core.run;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

public final class AgentRunStep {

    private final Long id;
    private final AgentRuntimeScope scope;
    private final Long runId;
    private final int stepNo;
    private final AgentRunStepType type;
    private final AgentRunStepStatus status;
    private final String idempotencyKey;
    private final Instant createdAt;
    private final Instant startedAt;
    private final Instant terminalAt;
    private final String terminalReasonCode;
    private final long versionNo;

    private AgentRunStep(
            Long id,
            AgentRuntimeScope scope,
            Long runId,
            int stepNo,
            AgentRunStepType type,
            AgentRunStepStatus status,
            String idempotencyKey,
            Instant createdAt,
            Instant startedAt,
            Instant terminalAt,
            String terminalReasonCode,
            long versionNo
    ) {
        this.id = AgentContracts.requirePositiveId(id, "id");
        this.scope = Objects.requireNonNull(scope, "scope must not be null");
        this.runId = AgentContracts.requirePositiveId(runId, "runId");
        this.stepNo = AgentContracts.requirePositive(stepNo, "stepNo");
        this.type = Objects.requireNonNull(type, "type must not be null");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        this.createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        this.startedAt = startedAt == null ? null : AgentContracts.requireInstant(startedAt, "startedAt");
        this.terminalAt = terminalAt == null ? null : AgentContracts.requireInstant(terminalAt, "terminalAt");
        this.terminalReasonCode = terminalReasonCode == null ? null : AgentContracts.requireNonBlank(terminalReasonCode, "terminalReasonCode");
        this.versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        validateTerminalFields();
    }

    public static AgentRunStep pending(
            Long id,
            AgentRuntimeScope scope,
            Long runId,
            int stepNo,
            AgentRunStepType type,
            String idempotencyKey,
            Instant createdAt
    ) {
        return new AgentRunStep(
                id,
                scope,
                runId,
                stepNo,
                type,
                AgentRunStepStatus.PENDING,
                idempotencyKey,
                createdAt,
                null,
                null,
                null,
                0L
        );
    }

    public static AgentRunStep rehydrate(
            Long id,
            AgentRuntimeScope scope,
            Long runId,
            int stepNo,
            AgentRunStepType type,
            AgentRunStepStatus status,
            String idempotencyKey,
            Instant createdAt,
            Instant startedAt,
            Instant terminalAt,
            String terminalReasonCode,
            long versionNo
    ) {
        return new AgentRunStep(
                id,
                scope,
                runId,
                stepNo,
                type,
                status,
                idempotencyKey,
                createdAt,
                startedAt,
                terminalAt,
                terminalReasonCode,
                versionNo
        );
    }

    public AgentRunStep start(Instant now) {
        ensureStatus(AgentRunStepStatus.PENDING, "start");
        return copy(AgentRunStepStatus.RUNNING, AgentContracts.requireInstant(now, "now"), null, null);
    }

    public AgentRunStep waitForExternal(Instant now) {
        ensureStatus(AgentRunStepStatus.RUNNING, "wait");
        AgentContracts.requireInstant(now, "now");
        return copy(AgentRunStepStatus.WAITING, startedAt, null, null);
    }

    public AgentRunStep resumeFromExternal(Instant now) {
        ensureStatus(AgentRunStepStatus.WAITING, "resume from external wait");
        AgentContracts.requireInstant(now, "now");
        return copy(AgentRunStepStatus.PENDING, null, null, null);
    }

    public AgentRunStep succeed(Instant now) {
        ensureActive("succeed");
        Instant requiredNow = AgentContracts.requireInstant(now, "now");
        return copy(AgentRunStepStatus.SUCCEEDED, terminalStartedAt(requiredNow), requiredNow, "AGENT_STEP_SUCCEEDED");
    }

    public AgentRunStep fail(String reasonCode, Instant now) {
        ensureActive("fail");
        Instant requiredNow = AgentContracts.requireInstant(now, "now");
        return copy(
                AgentRunStepStatus.FAILED,
                terminalStartedAt(requiredNow),
                requiredNow,
                AgentContracts.requireNonBlank(reasonCode, "reasonCode")
        );
    }

    public AgentRunStep cancel(Instant now) {
        ensureActive("cancel");
        Instant requiredNow = AgentContracts.requireInstant(now, "now");
        return copy(AgentRunStepStatus.CANCELLED, terminalStartedAt(requiredNow), requiredNow, "AGENT_STEP_CANCELLED");
    }

    private Instant terminalStartedAt(Instant now) {
        return startedAt == null ? now : startedAt;
    }

    private AgentRunStep copy(
            AgentRunStepStatus nextStatus,
            Instant nextStartedAt,
            Instant nextTerminalAt,
            String nextTerminalReasonCode
    ) {
        return new AgentRunStep(
                id,
                scope,
                runId,
                stepNo,
                type,
                nextStatus,
                idempotencyKey,
                createdAt,
                nextStartedAt,
                nextTerminalAt,
                nextTerminalReasonCode,
                versionNo + 1L
        );
    }

    private void ensureStatus(AgentRunStepStatus expected, String action) {
        if (status != expected) {
            throw new IllegalStateException("cannot " + action + " agent run step from " + status);
        }
    }

    private void ensureActive(String action) {
        if (isTerminal()) {
            throw new IllegalStateException("cannot " + action + " terminal agent run step");
        }
    }

    private boolean isTerminal() {
        return status == AgentRunStepStatus.SUCCEEDED
                || status == AgentRunStepStatus.FAILED
                || status == AgentRunStepStatus.CANCELLED;
    }

    private void validateTerminalFields() {
        if (status == AgentRunStepStatus.PENDING && startedAt != null) {
            throw new IllegalArgumentException("pending step must not contain startedAt");
        }
        if ((status == AgentRunStepStatus.RUNNING || status == AgentRunStepStatus.WAITING) && startedAt == null) {
            throw new IllegalArgumentException("active step requires startedAt");
        }
        if (isTerminal() && terminalAt == null) {
            throw new IllegalArgumentException("terminal step requires terminalAt");
        }
        if (isTerminal() && startedAt == null) {
            throw new IllegalArgumentException("terminal step requires startedAt");
        }
        if (!isTerminal() && (terminalAt != null || terminalReasonCode != null)) {
            throw new IllegalArgumentException("non-terminal step must not contain terminal fields");
        }
    }

    public Long id() {
        return id;
    }

    public AgentRuntimeScope scope() {
        return scope;
    }

    public Long runId() {
        return runId;
    }

    public int stepNo() {
        return stepNo;
    }

    public AgentRunStepType type() {
        return type;
    }

    public AgentRunStepStatus status() {
        return status;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public Instant terminalAt() {
        return terminalAt;
    }

    public String terminalReasonCode() {
        return terminalReasonCode;
    }

    public long versionNo() {
        return versionNo;
    }
}
