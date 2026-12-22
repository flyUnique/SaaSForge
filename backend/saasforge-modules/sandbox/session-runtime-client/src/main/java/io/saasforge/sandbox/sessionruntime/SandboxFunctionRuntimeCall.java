package io.saasforge.sandbox.sessionruntime;

import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

public final class SandboxFunctionRuntimeCall {

    public static final int MAX_REQUEST_BODY_BYTES = 2 * 1024 * 1024;

    private final String operationType;
    private final byte[] body;
    private final Instant deadline;
    private final String canonicalRequestDigest;
    private final String traceParent;

    public SandboxFunctionRuntimeCall(
            String operationType,
            byte[] body,
            Instant deadline,
            String canonicalRequestDigest,
            String traceParent
    ) {
        if (operationType == null || !operationType.matches("^[A-Z][A-Z0-9_]{0,63}$")) {
            throw new IllegalArgumentException("operationType must be a stable operation code");
        }
        byte[] source = Objects.requireNonNull(body, "body must not be null");
        if (source.length == 0 || source.length > MAX_REQUEST_BODY_BYTES) {
            throw new IllegalArgumentException("body must be nonempty and within the runtime request limit");
        }
        if (canonicalRequestDigest == null
                || !canonicalRequestDigest.matches("^sha256:[0-9a-f]{64}$")) {
            throw new IllegalArgumentException("canonicalRequestDigest must be a sha256 digest");
        }
        if (traceParent != null
                && !traceParent.matches("^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$")) {
            throw new IllegalArgumentException("traceParent must be a canonical W3C version 00 value");
        }
        this.operationType = operationType;
        this.body = source.clone();
        this.deadline = Objects.requireNonNull(deadline, "deadline must not be null");
        this.canonicalRequestDigest = canonicalRequestDigest;
        this.traceParent = traceParent;
    }

    public SandboxFunctionRuntimeCall(
            io.saasforge.sandbox.core.runtime.SandboxOperationType operationType,
            byte[] body,
            Instant deadline,
            String canonicalRequestDigest,
            String traceParent
    ) {
        this(Objects.requireNonNull(operationType, "operationType must not be null").name(),
                body, deadline, canonicalRequestDigest, traceParent);
    }

    public String operationType() {
        return operationType;
    }

    public byte[] body() {
        return body.clone();
    }

    public Instant deadline() {
        return deadline;
    }

    public String canonicalRequestDigest() {
        return canonicalRequestDigest;
    }

    public Optional<String> traceParent() {
        return Optional.ofNullable(traceParent);
    }

    @Override
    public boolean equals(Object candidate) {
        if (this == candidate) {
            return true;
        }
        if (!(candidate instanceof SandboxFunctionRuntimeCall that)) {
            return false;
        }
        return operationType.equals(that.operationType)
                && Arrays.equals(body, that.body)
                && deadline.equals(that.deadline)
                && canonicalRequestDigest.equals(that.canonicalRequestDigest)
                && Objects.equals(traceParent, that.traceParent);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(operationType, deadline, canonicalRequestDigest, traceParent);
        return 31 * result + Arrays.hashCode(body);
    }

    @Override
    public String toString() {
        return "SandboxFunctionRuntimeCall[operationType=" + operationType
                + ", body=[REDACTED], deadline=" + deadline
                + ", canonicalRequestDigest=" + canonicalRequestDigest
                + ", traceParent=" + (traceParent == null ? "empty" : "present") + "]";
    }
}
