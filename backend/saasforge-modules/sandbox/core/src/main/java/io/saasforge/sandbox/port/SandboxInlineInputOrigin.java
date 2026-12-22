package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.runtime.SandboxOperationOrigin;

import java.time.Instant;

/** Versioned private association stored in the operation's immutable request origin. */
public record SandboxInlineInputOrigin(long sessionId, long createOperationId, long artifactId, long fence, Instant deadline) {
    public static final String REFERENCE_PREFIX = "sandbox-inline-input:";
    public static final String REASON = "MANAGED_INLINE_INPUT";
    private static final String PREFIX = REFERENCE_PREFIX + "v1:";

    public SandboxInlineInputOrigin {
        if (sessionId <= 0 || createOperationId <= 0 || artifactId <= 0 || fence < 0 || deadline == null) {
            throw new IllegalArgumentException("Invalid Sandbox inline input origin");
        }
    }

    public SandboxOperationOrigin forActor(String actorType, Long actorId) {
        return new SandboxOperationOrigin(actorType, actorId,
                PREFIX + sessionId + ":" + createOperationId + ":" + artifactId + ":" + fence + ":" + deadline.toEpochMilli(), REASON);
    }

    public static boolean isManaged(SandboxOperationOrigin origin) {
        return origin != null && (REASON.equals(origin.reason())
                || origin.executionReference() != null && origin.executionReference().startsWith(REFERENCE_PREFIX));
    }

    public static SandboxInlineInputOrigin parse(SandboxOperationOrigin origin) {
        if (origin != null && REASON.equals(origin.reason()) && origin.executionReference() != null
                && origin.executionReference().startsWith(PREFIX)) {
            String[] fields = origin.executionReference().substring(PREFIX.length()).split(":", -1);
            if (fields.length == 5) {
                try {
                    var decoded = new SandboxInlineInputOrigin(Long.parseLong(fields[0]), Long.parseLong(fields[1]),
                            Long.parseLong(fields[2]), Long.parseLong(fields[3]), Instant.ofEpochMilli(Long.parseLong(fields[4])));
                    if (origin.equals(decoded.forActor(origin.actorType(), origin.actorId()))) return decoded;
                } catch (IllegalArgumentException malformed) {
                    // Fail closed with a message that carries no persisted identifier.
                }
            }
        }
        throw new IllegalArgumentException("Invalid Sandbox inline input origin");
    }
}
