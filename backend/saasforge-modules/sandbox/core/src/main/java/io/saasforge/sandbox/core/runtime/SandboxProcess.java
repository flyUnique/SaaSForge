package io.saasforge.sandbox.core.runtime;

import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

public final class SandboxProcess {

    private final Long id;
    private final SandboxRuntimeScope scope;
    private final Long sandboxId;
    private final Long operationId;
    private final String providerBindingDigest;
    private String providerProcessId;
    private SandboxProcessStatus status;
    private Integer exitCode;
    private long versionNo;
    private final Instant createdAt;
    private Instant updatedAt;

    public SandboxProcess(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            String providerBindingDigest,
            SandboxProcessStatus status,
            Instant now
    ) {
        this(id, scope, sandboxId, operationId, providerBindingDigest, null, status, null, now);
    }

    public SandboxProcess(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            String providerBindingDigest,
            String providerProcessId,
            SandboxProcessStatus status,
            Integer exitCode,
            Instant now
    ) {
        this.id = requirePositive(id, "id");
        this.scope = Objects.requireNonNull(scope, "scope must not be null");
        this.sandboxId = requirePositive(sandboxId, "sandboxId");
        this.operationId = requirePositive(operationId, "operationId");
        this.providerBindingDigest = requireDigest(providerBindingDigest, "providerBindingDigest");
        this.providerProcessId = requireOptionalText(providerProcessId, "providerProcessId");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.exitCode = validateExitCode(status, exitCode);
        this.createdAt = Objects.requireNonNull(now, "now must not be null");
        this.updatedAt = now;
    }

    public static SandboxProcess reconstitute(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            String providerBindingDigest,
            SandboxProcessStatus status,
            Instant createdAt,
            Instant updatedAt
    ) {
        return reconstitute(
                id,
                scope,
                sandboxId,
                operationId,
                providerBindingDigest,
                null,
                status,
                null,
                createdAt,
                updatedAt,
                0L
        );
    }

    public static SandboxProcess reconstitute(
            Long id,
            SandboxRuntimeScope scope,
            Long sandboxId,
            Long operationId,
            String providerBindingDigest,
            String providerProcessId,
            SandboxProcessStatus status,
            Integer exitCode,
            Instant createdAt,
            Instant updatedAt,
            long versionNo
    ) {
        SandboxProcess process = new SandboxProcess(
                id,
                scope,
                sandboxId,
                operationId,
                providerBindingDigest,
                providerProcessId,
                status,
                exitCode,
                Objects.requireNonNull(createdAt, "createdAt must not be null")
        );
        process.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        process.assignVersionNo(versionNo);
        return process;
    }

    public void transitionTo(SandboxProcessStatus next, Instant now) {
        Objects.requireNonNull(next, "next must not be null");
        Objects.requireNonNull(now, "now must not be null");
        if (status == SandboxProcessStatus.EXITED
                || status == SandboxProcessStatus.FAILED
                || status == SandboxProcessStatus.CANCELLED
                || status == SandboxProcessStatus.TIMED_OUT) {
            throw new IllegalStateException("terminal sandbox process cannot transition");
        }
        status = next;
        updatedAt = now;
    }

    public boolean acceptProviderState(
            String nextProviderProcessId,
            SandboxProcessStatus nextStatus,
            Integer nextExitCode,
            Instant now
    ) {
        nextProviderProcessId = requireOptionalText(nextProviderProcessId, "providerProcessId");
        nextStatus = Objects.requireNonNull(nextStatus, "nextStatus must not be null");
        nextExitCode = validateExitCode(nextStatus, nextExitCode);
        Objects.requireNonNull(now, "now must not be null");
        if (isTerminal(status)
                && (!Objects.equals(providerProcessId, nextProviderProcessId)
                || status != nextStatus
                || !Objects.equals(exitCode, nextExitCode))) {
            throw new IllegalStateException("terminal sandbox process cannot transition");
        }
        if (providerProcessId != null
                && nextProviderProcessId != null
                && !providerProcessId.equals(nextProviderProcessId)) {
            throw new IllegalStateException("sandbox process provider reference cannot change");
        }
        if (Objects.equals(providerProcessId, nextProviderProcessId)
                && status == nextStatus
                && Objects.equals(exitCode, nextExitCode)) {
            return false;
        }
        providerProcessId = nextProviderProcessId;
        status = nextStatus;
        exitCode = nextExitCode;
        updatedAt = now;
        return true;
    }

    public Long id() {
        return id;
    }

    public SandboxRuntimeScope scope() {
        return scope;
    }

    public Long sandboxId() {
        return sandboxId;
    }

    public Long operationId() {
        return operationId;
    }

    public String providerBindingDigest() {
        return providerBindingDigest;
    }

    public Optional<String> providerProcessId() {
        return Optional.ofNullable(providerProcessId);
    }

    public SandboxProcessStatus status() {
        return status;
    }

    public Optional<Integer> exitCode() {
        return Optional.ofNullable(exitCode);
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

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static long requireNonNegative(long value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must be non-negative");
        }
        return value;
    }

    private static String requireDigest(String value, String name) {
        if (value == null || !value.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException(name + " must be a sha256 digest");
        }
        return value;
    }

    private static String requireOptionalText(String value, String name) {
        if (value != null && value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static Integer validateExitCode(SandboxProcessStatus status, Integer exitCode) {
        if (status == SandboxProcessStatus.EXITED && exitCode == null) {
            throw new IllegalArgumentException("EXITED sandbox process requires exitCode");
        }
        if (exitCode != null && status != SandboxProcessStatus.EXITED) {
            throw new IllegalArgumentException("exitCode is valid only for EXITED sandbox process");
        }
        return exitCode;
    }

    private static boolean isTerminal(SandboxProcessStatus status) {
        return status == SandboxProcessStatus.EXITED
                || status == SandboxProcessStatus.FAILED
                || status == SandboxProcessStatus.CANCELLED
                || status == SandboxProcessStatus.TIMED_OUT;
    }
}
