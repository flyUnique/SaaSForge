package io.saasforge.fileparsing.core.tooldebug;

import tools.jackson.databind.JsonNode;
import java.time.Instant;

/** Session/Run/Staging/Call are technical processes; Artifact is an immutable accepted File fact. */
public final class ToolDebugRecords {
    private ToolDebugRecords() { }
    public enum State { PENDING, WAITING_RESOURCE, RUNNING, SUCCEEDED, FAILED, UNKNOWN }
    public enum FileState { RESERVED, UPLOADING, UPLOADED, PUBLISHED, DELETING }
    public record Session(Long id, ToolDebugScope scope, String toolCode, String toolVersion, String implementationDigest,
            Instant createdAt, Instant expiresAt) { }
    public record Run(Long id, ToolDebugScope scope, Long sessionId, String toolCode, String toolVersion,
            String implementationDigest, String idempotencyKey, JsonNode command, String commandDigest,
            Long asyncJobId, State state, Instant createdAt, Instant deadline, Instant startedAt, Instant finishedAt,
            String errorCode, Long outputArtifactId, int jobAttempt, long versionNo, Instant retentionExpiresAt,
            Instant referencesReleasedAt, Long cleanupJobId, Long inputArtifactId, int localRecoveryAttempts) {
        public Run(Long id, ToolDebugScope scope, Long sessionId, String toolCode, String toolVersion, String implementationDigest, String idempotencyKey, JsonNode command, String commandDigest, Long asyncJobId, State state, Instant createdAt, Instant deadline, Instant startedAt, Instant finishedAt, String errorCode, Long outputArtifactId, int jobAttempt, long versionNo, Instant retentionExpiresAt, Instant referencesReleasedAt, Long cleanupJobId, Long inputArtifactId) {
            this(id,scope,sessionId,toolCode,toolVersion,implementationDigest,idempotencyKey,command,commandDigest,asyncJobId,state,createdAt,deadline,startedAt,finishedAt,errorCode,outputArtifactId,jobAttempt,versionNo,retentionExpiresAt,referencesReleasedAt,cleanupJobId,inputArtifactId,0);
        }
        public Run(Long id, ToolDebugScope scope, Long sessionId, String toolCode, String toolVersion,
                String implementationDigest, String idempotencyKey, JsonNode command, String commandDigest,
                Long asyncJobId, State state, Instant createdAt, Instant deadline, Instant startedAt, Instant finishedAt,
                String errorCode, Long outputArtifactId, int jobAttempt, long versionNo, Instant retentionExpiresAt,
                Instant referencesReleasedAt, Long cleanupJobId) {
            this(id,scope,sessionId,toolCode,toolVersion,implementationDigest,idempotencyKey,command,commandDigest,asyncJobId,state,createdAt,deadline,startedAt,finishedAt,errorCode,outputArtifactId,jobAttempt,versionNo,retentionExpiresAt,referencesReleasedAt,cleanupJobId,
                command.path("inputArtifactId").isTextual()?Long.valueOf(command.path("inputArtifactId").asString()):null);
        }
        public Run { command = command.deepCopy(); }
        @Override public JsonNode command() { return command.deepCopy(); }
        public boolean terminal() { return state == State.SUCCEEDED || state == State.FAILED || state == State.UNKNOWN; }
    }
    public record FileInput(Long artifactId, Long fileId, String fileCode, String filename, String contentType,
            long sizeBytes, String digest) { }
    public record Artifact(Long id, ToolDebugScope scope, Long sessionId, Long runId, String role,
            Long parentArtifactId, Long fileId, String fileCode, String filename, String contentType, long sizeBytes,
            String digest, String executionReference, Instant createdAt) {
        public FileInput input() { return new FileInput(id, fileId, fileCode, filename, contentType, sizeBytes, digest); }
    }
    public record Staging(Long id, ToolDebugScope scope, Long sessionId, Long runId, Long asyncJobId, int jobAttempt,
            String role, Long parentArtifactId, Long fileId, String fileCode, String filename, String contentType,
            long sizeBytes, String digest, String executionReference, FileState state, Instant createdAt,
            Instant hardDeadline, Instant nextCleanupAt, Long cleanupJobId, long versionNo,
            io.saasforge.security.TenantContext tenantContext, io.saasforge.security.AppContext appContext) { }
    public record NativeCall(Long id, ToolDebugScope scope, Long runId, String callIdentity, String nativeKind,
            Long nativeId, String state, JsonNode fact, String executionReference, Instant createdAt, Instant updatedAt) {
        public NativeCall { fact = fact.deepCopy(); }
        @Override public JsonNode fact() { return fact.deepCopy(); }
    }
}
