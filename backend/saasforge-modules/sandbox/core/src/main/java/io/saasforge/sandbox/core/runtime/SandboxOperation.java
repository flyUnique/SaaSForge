package io.saasforge.sandbox.core.runtime;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderEffectState;

import java.time.Instant;
import java.util.Objects;

public final class SandboxOperation {

    private final Long id;
    private final SandboxRuntimeScope scope;
    private final Long sandboxId;
    private final SandboxOperationType operationType;
    private final String canonicalRequestDigest;
    private final String idempotencyKey;
    private SandboxOperationStatus status;
    private SandboxError error;
    private SandboxOperationOrigin origin;
    private SandboxProviderEffectState providerEffect;
    private long fencingToken;
    private long versionNo;
    private final Instant createdAt;
    private Instant updatedAt;

    private SandboxOperation(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            SandboxOperationType operationType,
            String canonicalRequestDigest,
            String idempotencyKey,
            Instant now
    ) {
        this.id = requirePositive(id, "id");
        this.scope = Objects.requireNonNull(scope, "scope must not be null");
        this.sandboxId = requirePositive(sandboxId, "sandboxId");
        this.operationType = Objects.requireNonNull(operationType, "operationType must not be null");
        this.canonicalRequestDigest = requireDigest(canonicalRequestDigest, "canonicalRequestDigest");
        this.idempotencyKey = requireText(idempotencyKey, "idempotencyKey");
        this.createdAt = Objects.requireNonNull(now, "now must not be null");
        this.updatedAt = now;
        this.status = SandboxOperationStatus.PENDING;
        this.providerEffect = SandboxProviderEffectState.initial();
        this.fencingToken = 0L;
        this.versionNo = 0L;
    }

    public static SandboxOperation pending(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            SandboxOperationType operationType,
            String canonicalRequestDigest,
            String idempotencyKey,
            Instant now
    ) {
        return new SandboxOperation(id, scope, sandboxId, operationType, canonicalRequestDigest, idempotencyKey, now);
    }

    public static SandboxOperation reconstitute(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            SandboxOperationType operationType,
            String canonicalRequestDigest,
            String idempotencyKey,
            SandboxOperationStatus status,
            SandboxError error,
            long fencingToken,
            Instant createdAt,
            Instant updatedAt
    ) {
        return reconstitute(
                id,
                scope,
                sandboxId,
                operationType,
                canonicalRequestDigest,
                idempotencyKey,
                status,
                error,
                fencingToken,
                0L,
                createdAt,
                updatedAt
        );
    }

    public static SandboxOperation reconstitute(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            SandboxOperationType operationType,
            String canonicalRequestDigest,
            String idempotencyKey,
            SandboxOperationStatus status,
            SandboxError error,
            long fencingToken,
            long versionNo,
            Instant createdAt,
            Instant updatedAt
    ) {
        SandboxOperation operation = new SandboxOperation(
                id,
                scope,
                sandboxId,
                operationType,
                canonicalRequestDigest,
                idempotencyKey,
                Objects.requireNonNull(createdAt, "createdAt must not be null")
        );
        operation.status = Objects.requireNonNull(status, "status must not be null");
        operation.error = error;
        if (fencingToken < 0) {
            throw new IllegalArgumentException("fencingToken must be non-negative");
        }
        operation.fencingToken = fencingToken;
        operation.versionNo = requireNonNegative(versionNo, "versionNo");
        operation.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        return operation;
    }

    public static SandboxOperation reconstitute(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            SandboxOperationType operationType,
            String canonicalRequestDigest,
            String idempotencyKey,
            SandboxOperationStatus status,
            SandboxError error,
            SandboxProviderEffectState providerEffect,
            long fencingToken,
            long versionNo,
            Instant createdAt,
            Instant updatedAt
    ) {
        SandboxOperation operation = reconstitute(
                id,
                scope,
                sandboxId,
                operationType,
                canonicalRequestDigest,
                idempotencyKey,
                status,
                error,
                fencingToken,
                versionNo,
                createdAt,
                updatedAt
        );
        operation.providerEffect = Objects.requireNonNull(providerEffect, "providerEffect must not be null");
        return operation;
    }

    public void markInFlight(Instant now, long expectedFence) {
        requireCurrentFence(expectedFence);
        requireStatus(SandboxOperationStatus.PENDING);
        advance(SandboxOperationStatus.IN_FLIGHT, now);
    }

    /** Re-deliver the same provider identity; only the technical delivery attempt changes. */
    public void requestReconciliation(Instant now) {
        requireStatus(SandboxOperationStatus.UNKNOWN);
        advance(SandboxOperationStatus.PENDING, now);
    }

    public void accept(Instant now, long expectedFence) {
        requireCurrentFence(expectedFence);
        requireStatus(SandboxOperationStatus.IN_FLIGHT);
        advance(SandboxOperationStatus.ACCEPTED, now);
    }

    public void complete(Instant now, long expectedFence) {
        requireCurrentFence(expectedFence);
        if (status != SandboxOperationStatus.IN_FLIGHT && status != SandboxOperationStatus.ACCEPTED) {
            throw new IllegalStateException("operation cannot complete from " + status);
        }
        error = null;
        advance(SandboxOperationStatus.SUCCEEDED, now);
    }

    public void fail(Instant now, long expectedFence, SandboxError failure) {
        requireCurrentFence(expectedFence);
        if (isTerminal()) {
            throw new IllegalStateException("terminal operation cannot fail again");
        }
        error = Objects.requireNonNull(failure, "failure must not be null");
        advance(SandboxOperationStatus.FAILED, now);
    }

    public void cancel(Instant now, long expectedFence, SandboxError cancellation) {
        requireCurrentFence(expectedFence);
        if (isTerminal()) {
            throw new IllegalStateException("terminal operation cannot cancel again");
        }
        error = Objects.requireNonNull(cancellation, "cancellation must not be null");
        advance(SandboxOperationStatus.CANCELLED, now);
    }

    public void markUnknown(Instant now, long expectedFence, SandboxError unknown) {
        requireCurrentFence(expectedFence);
        if (status != SandboxOperationStatus.IN_FLIGHT && status != SandboxOperationStatus.ACCEPTED) {
            throw new IllegalStateException("operation cannot become UNKNOWN from " + status);
        }
        error = Objects.requireNonNull(unknown, "unknown must not be null");
        advance(SandboxOperationStatus.UNKNOWN, now);
    }

    public Long id() {
        return id;
    }

    public SandboxOperationOrigin origin() {
        return origin;
    }

    /** Attach once before insertion, or restore the original persisted request origin. */
    public void recordOrigin(SandboxOperationOrigin requestOrigin) {
        Objects.requireNonNull(requestOrigin, "requestOrigin must not be null");
        if (origin != null) {
            throw new IllegalStateException("operation origin is immutable");
        }
        origin = requestOrigin;
    }

    public SandboxRuntimeScope scope() {
        return scope;
    }

    public Long sandboxId() {
        return sandboxId;
    }

    public SandboxOperationType operationType() {
        return operationType;
    }

    public String canonicalRequestDigest() {
        return canonicalRequestDigest;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public SandboxOperationStatus status() {
        return status;
    }

    public SandboxError error() {
        return error;
    }

    public SandboxProviderEffectState providerEffect() {
        return providerEffect;
    }

    public boolean advanceProviderEffect(
            long expectedEffectVersion,
            SandboxProviderEffectPhase expectedPhase,
            SandboxProviderEffectPhase nextPhase,
            String providerReferenceDigest,
            Instant now
    ) {
        Objects.requireNonNull(expectedPhase, "expectedPhase must not be null");
        Objects.requireNonNull(now, "now must not be null");
        if (providerEffect.version() != expectedEffectVersion || providerEffect.phase() != expectedPhase) {
            return false;
        }
        providerEffect = providerEffect.advance(nextPhase, providerReferenceDigest);
        updatedAt = now;
        return true;
    }

    public long fencingToken() {
        return fencingToken;
    }

    public long versionNo() {
        return versionNo;
    }

    public void assignVersionNo(long nextVersionNo) {
        versionNo = requireNonNegative(nextVersionNo, "versionNo");
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    private void advance(SandboxOperationStatus next, Instant now) {
        status = Objects.requireNonNull(next, "next must not be null");
        updatedAt = Objects.requireNonNull(now, "now must not be null");
        fencingToken++;
    }

    private void requireStatus(SandboxOperationStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("operation status is " + status + ", expected " + expected);
        }
    }

    private void requireCurrentFence(long expectedFence) {
        if (fencingToken != expectedFence) {
            throw new SandboxLeaseLostException("stale sandbox operation fence");
        }
    }

    private boolean isTerminal() {
        return status == SandboxOperationStatus.SUCCEEDED
                || status == SandboxOperationStatus.FAILED
                || status == SandboxOperationStatus.CANCELLED
                || status == SandboxOperationStatus.UNKNOWN;
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String requireDigest(String value, String name) {
        String text = requireText(value, name);
        if (!text.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return text;
    }

    private static long requireNonNegative(long value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must be non-negative");
        }
        return value;
    }
}
