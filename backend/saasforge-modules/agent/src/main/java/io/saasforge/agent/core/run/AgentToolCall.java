package io.saasforge.agent.core.run;

import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

public final class AgentToolCall {

    private final String sdkToolCallId;
    private final Long id;
    private final AgentRuntimeScope scope;
    private final Long runId;
    private final Long stepId;
    private final Long capabilityVersionId;
    private final AgentCapabilityRef capabilityRef;
    private final AgentStoredPayload storedArguments;
    private final Instant argumentsRetentionExpiresAt;
    private final AgentPayloadDigest argumentFingerprint;
    private final AgentCapabilityRiskLevel riskLevel;
    private final AgentApprovalMode minimumApprovalMode;
    private final String idempotencyKey;
    private final AgentToolCallStatus status;
    private final Long approvalId;
    private final String executionReceipt;
    private final AgentStoredPayload storedResult;
    private final Instant resultRetentionExpiresAt;
    private final AgentPayloadDigest resultFingerprint;
    private final AgentPayloadDigest attemptOutputFingerprint;
    private final String safeErrorCode;
    private final Instant createdAt;
    private final Instant startedAt;
    private final Instant terminalAt;
    private final long versionNo;

    private AgentToolCall(
            Long id,
            AgentRuntimeScope scope,
            Long runId,
            Long stepId,
            Long capabilityVersionId,
            AgentCapabilityRef capabilityRef,
            AgentStoredPayload storedArguments,
            Instant argumentsRetentionExpiresAt,
            AgentPayloadDigest argumentFingerprint,
            AgentCapabilityRiskLevel riskLevel,
            AgentApprovalMode minimumApprovalMode,
            String idempotencyKey,
            AgentToolCallStatus status,
            Long approvalId,
            String executionReceipt,
            AgentStoredPayload storedResult,
            Instant resultRetentionExpiresAt,
            AgentPayloadDigest resultFingerprint,
            AgentPayloadDigest attemptOutputFingerprint,
            String safeErrorCode,
            Instant createdAt,
            Instant startedAt,
            Instant terminalAt,
            long versionNo,
            String sdkToolCallId) {
        this.sdkToolCallId = sdkToolCallId;
        if (sdkToolCallId != null && !sdkToolCallId.matches("[!-~]{1,256}")) {
            throw new IllegalArgumentException("AGENT_SDK_TOOL_ID_INVALID");
        }
        this.id = AgentContracts.requirePositiveId(id, "id");
        this.scope = Objects.requireNonNull(scope, "scope must not be null");
        this.runId = AgentContracts.requirePositiveId(runId, "runId");
        this.stepId = AgentContracts.requirePositiveId(stepId, "stepId");
        this.capabilityVersionId =
                AgentContracts.requirePositiveId(capabilityVersionId, "capabilityVersionId");
        this.capabilityRef =
                Objects.requireNonNull(capabilityRef, "capabilityRef must not be null");
        this.storedArguments =
                Objects.requireNonNull(storedArguments, "storedArguments must not be null");
        this.argumentsRetentionExpiresAt = AgentContracts.requireInstant(
                argumentsRetentionExpiresAt,
                "argumentsRetentionExpiresAt"
        );
        this.argumentFingerprint =
                Objects.requireNonNull(argumentFingerprint, "argumentFingerprint must not be null");
        this.riskLevel = Objects.requireNonNull(riskLevel, "riskLevel must not be null");
        this.minimumApprovalMode =
                Objects.requireNonNull(minimumApprovalMode, "minimumApprovalMode must not be null");
        this.idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.approvalId =
                approvalId == null
                        ? null
                        : AgentContracts.requirePositiveId(approvalId, "approvalId");
        this.executionReceipt =
                executionReceipt == null
                        ? null
                        : AgentContracts.requireNonBlank(executionReceipt, "executionReceipt");
        this.storedResult = storedResult;
        this.resultRetentionExpiresAt =
                resultRetentionExpiresAt == null
                        ? null
                        : AgentContracts.requireInstant(
                                resultRetentionExpiresAt, "resultRetentionExpiresAt");
        this.resultFingerprint = resultFingerprint;
        this.attemptOutputFingerprint = attemptOutputFingerprint;
        this.safeErrorCode =
                safeErrorCode == null
                        ? null
                        : AgentContracts.requireNonBlank(safeErrorCode, "safeErrorCode");
        this.createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        this.startedAt =
                startedAt == null ? null : AgentContracts.requireInstant(startedAt, "startedAt");
        this.terminalAt =
                terminalAt == null ? null : AgentContracts.requireInstant(terminalAt, "terminalAt");
        this.versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        validateStoredPayload(
                "arguments",
                this.storedArguments,
                this.argumentFingerprint,
                this.argumentsRetentionExpiresAt);
        if (this.storedResult != null) {
            if (this.resultRetentionExpiresAt == null || this.resultFingerprint == null) {
                throw new IllegalArgumentException(
                        "stored result requires retention expiry and result fingerprint");
            }
            validateStoredPayload(
                    "result",
                    this.storedResult,
                    this.resultFingerprint,
                    this.resultRetentionExpiresAt);
        }
        if (this.storedResult == null && (this.resultRetentionExpiresAt != null || this.resultFingerprint != null)) {
            throw new IllegalArgumentException(
                    "result retention and fingerprint require stored result");
        }
        validateStatusPayloadFields();
    }

    public static AgentToolCall propose(
            Long id,
            AgentRuntimeScope scope,
            Long runId,
            Long stepId,
            Long capabilityVersionId,
            AgentCapabilityRef capabilityRef,
            AgentStoredPayload storedArguments,
            AgentPayloadDigest argumentFingerprint,
            AgentCapabilityRiskLevel riskLevel,
            AgentApprovalMode minimumApprovalMode,
            String idempotencyKey,
            Instant createdAt
    ) {
        return propose(
                id,
                scope,
                runId,
                stepId,
                capabilityVersionId,
                capabilityRef,
                storedArguments,
                argumentFingerprint,
                createdAt,
                riskLevel,
                minimumApprovalMode,
                idempotencyKey,
                createdAt
        );
    }

    public static AgentToolCall propose(
            Long id,
            AgentRuntimeScope scope,
            Long runId,
            Long stepId,
            Long capabilityVersionId,
            AgentCapabilityRef capabilityRef,
            AgentStoredPayload storedArguments,
            AgentPayloadDigest argumentFingerprint,
            Instant argumentsRetentionExpiresAt,
            AgentCapabilityRiskLevel riskLevel,
            AgentApprovalMode minimumApprovalMode,
            String idempotencyKey,
            Instant createdAt
    ) {
        return new AgentToolCall(
                id,
                scope,
                runId,
                stepId,
                capabilityVersionId,
                capabilityRef,
                storedArguments,
                argumentsRetentionExpiresAt,
                argumentFingerprint,
                riskLevel,
                minimumApprovalMode,
                idempotencyKey,
                AgentToolCallStatus.PROPOSED,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                createdAt,
                null,
                null,
                0L,
                null);
    }

    public static AgentToolCall rehydrate(
            Long id,
            AgentRuntimeScope scope,
            Long runId,
            Long stepId,
            Long capabilityVersionId,
            AgentCapabilityRef capabilityRef,
            AgentStoredPayload storedArguments,
            Instant argumentsRetentionExpiresAt,
            AgentPayloadDigest argumentFingerprint,
            AgentCapabilityRiskLevel riskLevel,
            AgentApprovalMode minimumApprovalMode,
            String idempotencyKey,
            AgentToolCallStatus status,
            Long approvalId,
            String executionReceipt,
            AgentStoredPayload storedResult,
            Instant resultRetentionExpiresAt,
            AgentPayloadDigest resultFingerprint,
            AgentPayloadDigest attemptOutputFingerprint,
            String safeErrorCode,
            Instant createdAt,
            Instant startedAt,
            Instant terminalAt,
            long versionNo
    ) {
        return new AgentToolCall(
                id,
                scope,
                runId,
                stepId,
                capabilityVersionId,
                capabilityRef,
                storedArguments,
                argumentsRetentionExpiresAt,
                argumentFingerprint,
                riskLevel,
                minimumApprovalMode,
                idempotencyKey,
                status,
                approvalId,
                executionReceipt,
                storedResult,
                resultRetentionExpiresAt,
                resultFingerprint,
                attemptOutputFingerprint,
                safeErrorCode,
                createdAt,
                startedAt,
                terminalAt,
                versionNo,
                null);
    }

    public AgentToolCall waitForApproval(Long approvalId, Instant now) {
        ensureStatus(AgentToolCallStatus.PROPOSED, "wait for approval");
        AgentContracts.requireInstant(now, "now");
        return copy(
                AgentToolCallStatus.WAITING_APPROVAL,
                AgentContracts.requirePositiveId(approvalId, "approvalId"),
                executionReceipt,
                storedResult,
                resultRetentionExpiresAt,
                resultFingerprint,
                attemptOutputFingerprint,
                safeErrorCode,
                startedAt,
                null
        );
    }

    public AgentToolCall approve(Instant now) {
        ensureStatus(AgentToolCallStatus.WAITING_APPROVAL, "approve");
        AgentContracts.requireInstant(now, "now");
        return copy(
                AgentToolCallStatus.APPROVED,
                approvalId,
                executionReceipt,
                storedResult,
                resultRetentionExpiresAt,
                resultFingerprint,
                attemptOutputFingerprint,
                safeErrorCode,
                startedAt,
                null
        );
    }

    public AgentToolCall startExecution(String executionReceipt, Instant now) {
        if (status != AgentToolCallStatus.PROPOSED && status != AgentToolCallStatus.APPROVED) {
            throw new IllegalStateException("cannot start tool execution from " + status);
        }
        return copy(
                AgentToolCallStatus.EXECUTING,
                approvalId,
                AgentContracts.requireNonBlank(executionReceipt, "executionReceipt"),
                storedResult,
                resultRetentionExpiresAt,
                resultFingerprint,
                attemptOutputFingerprint,
                safeErrorCode,
                AgentContracts.requireInstant(now, "now"),
                null
        );
    }

    public AgentToolCall succeed(
            AgentStoredPayload storedResult,
            AgentPayloadDigest resultFingerprint,
            Instant now
    ) {
        return succeed(storedResult, resultFingerprint, now, now);
    }

    public AgentToolCall succeed(
            AgentStoredPayload storedResult,
            AgentPayloadDigest resultFingerprint,
            Instant resultRetentionExpiresAt,
            Instant now
    ) {
        ensureStatus(AgentToolCallStatus.EXECUTING, "succeed");
        return copy(
                AgentToolCallStatus.SUCCEEDED,
                approvalId,
                executionReceipt,
                Objects.requireNonNull(storedResult, "storedResult must not be null"),
                AgentContracts.requireInstant(resultRetentionExpiresAt, "resultRetentionExpiresAt"),
                Objects.requireNonNull(resultFingerprint, "resultFingerprint must not be null"),
                attemptOutputFingerprint,
                safeErrorCode,
                startedAt,
                AgentContracts.requireInstant(now, "now")
        );
    }

    public AgentToolCall fail(String safeErrorCode, AgentPayloadDigest attemptOutputFingerprint, Instant now) {
        ensureStatus(AgentToolCallStatus.EXECUTING, "fail");
        return copy(
                AgentToolCallStatus.FAILED,
                approvalId,
                executionReceipt,
                storedResult,
                resultRetentionExpiresAt,
                resultFingerprint,
                attemptOutputFingerprint,
                AgentContracts.requireNonBlank(safeErrorCode, "safeErrorCode"),
                startedAt,
                AgentContracts.requireInstant(now, "now")
        );
    }

    public AgentToolCall markUnknown(
            String safeErrorCode,
            AgentPayloadDigest attemptOutputFingerprint,
            Instant now
    ) {
        ensureStatus(AgentToolCallStatus.EXECUTING, "mark unknown");
        return copy(
                AgentToolCallStatus.UNKNOWN,
                approvalId,
                executionReceipt,
                null,
                null,
                null,
                attemptOutputFingerprint,
                AgentContracts.requireNonBlank(safeErrorCode, "safeErrorCode"),
                startedAt,
                AgentContracts.requireInstant(now, "now")
        );
    }

    public AgentToolCall reject(Instant now) {
        ensureStatus(AgentToolCallStatus.WAITING_APPROVAL, "reject");
        return copy(
                AgentToolCallStatus.REJECTED,
                approvalId,
                executionReceipt,
                storedResult,
                resultRetentionExpiresAt,
                resultFingerprint,
                attemptOutputFingerprint,
                "AGENT_TOOL_REJECTED",
                startedAt,
                AgentContracts.requireInstant(now, "now")
        );
    }

    public AgentToolCall expire(Instant now) {
        if (status != AgentToolCallStatus.PROPOSED
                && status != AgentToolCallStatus.WAITING_APPROVAL
                && status != AgentToolCallStatus.APPROVED) {
            throw new IllegalStateException("cannot expire tool call from " + status);
        }
        return copy(
                AgentToolCallStatus.EXPIRED,
                approvalId,
                executionReceipt,
                storedResult,
                resultRetentionExpiresAt,
                resultFingerprint,
                attemptOutputFingerprint,
                "AGENT_TOOL_EXPIRED",
                startedAt,
                AgentContracts.requireInstant(now, "now")
        );
    }

    public AgentToolCall cancel(Instant now) {
        if (status != AgentToolCallStatus.PROPOSED
                && status != AgentToolCallStatus.WAITING_APPROVAL
                && status != AgentToolCallStatus.APPROVED) {
            throw new IllegalStateException("cannot cancel tool call from " + status);
        }
        return copy(
                AgentToolCallStatus.CANCELLED,
                approvalId,
                executionReceipt,
                storedResult,
                resultRetentionExpiresAt,
                resultFingerprint,
                attemptOutputFingerprint,
                "AGENT_TOOL_CANCELLED",
                startedAt,
                AgentContracts.requireInstant(now, "now")
        );
    }

    private AgentToolCall copy(
            AgentToolCallStatus nextStatus,
            Long nextApprovalId,
            String nextExecutionReceipt,
            AgentStoredPayload nextStoredResult,
            Instant nextResultRetentionExpiresAt,
            AgentPayloadDigest nextResultFingerprint,
            AgentPayloadDigest nextAttemptOutputFingerprint,
            String nextSafeErrorCode,
            Instant nextStartedAt,
            Instant nextTerminalAt
    ) {
        return new AgentToolCall(
                id,
                scope,
                runId,
                stepId,
                capabilityVersionId,
                capabilityRef,
                storedArguments,
                argumentsRetentionExpiresAt,
                argumentFingerprint,
                riskLevel,
                minimumApprovalMode,
                idempotencyKey,
                nextStatus,
                nextApprovalId,
                nextExecutionReceipt,
                nextStoredResult,
                nextResultRetentionExpiresAt,
                nextResultFingerprint,
                nextAttemptOutputFingerprint,
                nextSafeErrorCode,
                createdAt,
                nextStartedAt,
                nextTerminalAt,
                versionNo + 1L,
                sdkToolCallId);
    }

    private void ensureStatus(AgentToolCallStatus expected, String action) {
        if (status != expected) {
            throw new IllegalStateException("cannot " + action + " tool call from " + status);
        }
    }

    private static void validateStoredPayload(
            String payloadName,
            AgentStoredPayload payload,
            AgentPayloadDigest fingerprint,
            Instant retentionExpiresAt
    ) {
        if (!payload.digest().equals(fingerprint.digest())) {
            throw new IllegalArgumentException(
                    payloadName + " fingerprint must match stored payload digest");
        }
        if (payload.isRedacted() && payload.redactedAt().isBefore(retentionExpiresAt)) {
            throw new IllegalArgumentException(
                    payloadName + " redaction must be at or after retention expiry");
        }
    }

    private boolean isTerminal() {
        return status == AgentToolCallStatus.SUCCEEDED
                || status == AgentToolCallStatus.FAILED
                || status == AgentToolCallStatus.UNKNOWN
                || status == AgentToolCallStatus.REJECTED
                || status == AgentToolCallStatus.EXPIRED
                || status == AgentToolCallStatus.CANCELLED;
    }

    private void validateStatusPayloadFields() {
        if (isTerminal() && terminalAt == null) {
            throw new IllegalArgumentException("terminal tool call requires terminalAt");
        }
        if (!isTerminal() && terminalAt != null) {
            throw new IllegalArgumentException(
                    "non-terminal tool call must not contain terminalAt");
        }
        if (status == AgentToolCallStatus.SUCCEEDED && (storedResult == null || resultFingerprint == null)) {
            throw new IllegalArgumentException(
                    "successful tool call requires stored result and result fingerprint");
        }
        if (status == AgentToolCallStatus.UNKNOWN && storedResult != null) {
            throw new IllegalArgumentException(
                    "UNKNOWN tool call must not contain a stored result payload");
        }
        if ((status == AgentToolCallStatus.EXECUTING || status == AgentToolCallStatus.SUCCEEDED
                || status == AgentToolCallStatus.FAILED || status == AgentToolCallStatus.UNKNOWN)
                && executionReceipt == null) {
            throw new IllegalArgumentException(status + " tool call requires executionReceipt");
        }
    }

    public String sdkToolCallId() {
        return sdkToolCallId;
    }

    /** Adds the immutable provider identity, including when rehydrating a stored receipt. */
    public AgentToolCall withSdkToolCallId(String value) {
        if (sdkToolCallId != null && !sdkToolCallId.equals(value)) {
            throw new IllegalStateException("AGENT_SDK_TOOL_ID_IMMUTABLE");
        }
        return new AgentToolCall(
                id,
                scope,
                runId,
                stepId,
                capabilityVersionId,
                capabilityRef,
                storedArguments,
                argumentsRetentionExpiresAt,
                argumentFingerprint,
                riskLevel,
                minimumApprovalMode,
                idempotencyKey,
                status,
                approvalId,
                executionReceipt,
                storedResult,
                resultRetentionExpiresAt,
                resultFingerprint,
                attemptOutputFingerprint,
                safeErrorCode,
                createdAt,
                startedAt,
                terminalAt,
                versionNo,
                value);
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

    public Long stepId() {
        return stepId;
    }

    public Long capabilityVersionId() {
        return capabilityVersionId;
    }

    public AgentCapabilityRef capabilityRef() {
        return capabilityRef;
    }

    public AgentStoredPayload storedArguments() {
        return storedArguments;
    }

    public Instant argumentsRetentionExpiresAt() {
        return argumentsRetentionExpiresAt;
    }

    public AgentPayloadDigest argumentFingerprint() {
        return argumentFingerprint;
    }

    public AgentCapabilityRiskLevel riskLevel() {
        return riskLevel;
    }

    public AgentApprovalMode minimumApprovalMode() {
        return minimumApprovalMode;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public AgentToolCallStatus status() {
        return status;
    }

    public Long approvalId() {
        return approvalId;
    }

    public String executionReceipt() {
        return executionReceipt;
    }

    public AgentStoredPayload storedResult() {
        return storedResult;
    }

    public Instant resultRetentionExpiresAt() {
        return resultRetentionExpiresAt;
    }

    public AgentPayloadDigest resultFingerprint() {
        return resultFingerprint;
    }

    public AgentPayloadDigest attemptOutputFingerprint() {
        return attemptOutputFingerprint;
    }

    public String safeErrorCode() {
        return safeErrorCode;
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

    public long versionNo() {
        return versionNo;
    }
}
