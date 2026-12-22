package io.saasforge.file.domain;

import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.AuthenticationMethod;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Durable original effect identity. This is not a credential or a grant to perform network IO. */
public record StorageWriteObligation(
        Identity identity, Target target, Execution requestedBy, WireResult wireResult, UUID dispatchToken,
        Instant dispatchDeadline, Instant wireStartedAt, Instant returnedAt, Instant drainedAt, String drainEvidence,
        Instant observedAt, io.saasforge.file.port.ObjectMetadata observedObject, Ownership ownership, UUID cleanupToken, Long cleanupJobId, Instant reservedAt
) {
    public enum Mode { DIRECT, PRESIGNED, BOUNDED_PRESIGNED }
    public enum WireResult { NONE, RETURNED, UNKNOWN }
    public enum Ownership { UNADOPTED, ADOPTED, CLEANUP_CLAIMED, CLEANED }

    /** Immutable registered coordinates. A null MinIO bounded region represents an unavailable predecessor reader. */
    public record Target(Long revisionId, String provider, String bucket, String endpoint, String region, String boundedReadRegion) {
        public Target {
            positive(revisionId, "revisionId");
            if (!"MINIO".equals(provider) && !"COS".equals(provider)) throw new IllegalArgumentException("native storage provider required");
            text(bucket, "bucket");
            text(endpoint, "endpoint");
            text(region, "region");
            if (boundedReadRegion != null) {
                if (!"MINIO".equals(provider)) throw new IllegalArgumentException("COS has no separate MinIO bounded-read region");
                text(boundedReadRegion, "independent bounded-read region");
            }
            URI uri = URI.create(endpoint);
            if (!("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) || uri.getHost() == null
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null)
                throw new IllegalArgumentException("nonsecret exact storage endpoint required");
        }
    }

    /** Owner and original App binding are independent from the actual execution tenant. */
    public record Identity(
            Long obligationId, Long ownerTenantId, Long sourceAppId, Long fileId, Long bindingId,
            Long targetRevisionId, String objectKey, String fileCode, String bizType, String bizId,
            String bizRole, String contentType, Long sizeBytes, String checksumSha256, Mode mode,
            Instant presignExpiresAt, String idempotencyKey
    ) {
        public Identity {
            positive(obligationId, "obligationId");
            if (idempotencyKey != null) text(idempotencyKey, "idempotencyKey");
            positive(ownerTenantId, "ownerTenantId");
            positive(sourceAppId, "sourceAppId");
            positive(fileId, "fileId");
            positive(bindingId, "bindingId");
            positive(targetRevisionId, "targetRevisionId");
            text(objectKey, "objectKey");
            text(fileCode, "fileCode");
            text(bizType, "bizType");
            text(bizId, "bizId");
            text(bizRole, "bizRole");
            text(contentType, "contentType");
            if (sizeBytes == null || sizeBytes < 0) throw new IllegalArgumentException("sizeBytes must be nonnegative");
            if (checksumSha256 != null && !checksumSha256.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("invalid sha256");
            Objects.requireNonNull(mode, "mode");
            if (mode == Mode.DIRECT && checksumSha256 == null) throw new IllegalArgumentException("direct checksum required");
            if (presignExpiresAt != null) presignExpiresAt = presignExpiresAt.truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            if ((mode != Mode.DIRECT) != (presignExpiresAt != null)) throw new IllegalArgumentException("presign expiry shape invalid");
        }
    }

    /** Trusted internal execution provenance, never accepted from a request body. */
    public record Execution(Long tenantId, Long sourceAppId, FileActorType actorType, Long actorId,
                            Long sessionId, String executionReference) {
        public Execution {
            positive(tenantId, "execution tenantId");
            if (sourceAppId != null) positive(sourceAppId, "execution sourceAppId");
            Objects.requireNonNull(actorType, "actorType");
            if (actorType == FileActorType.SYSTEM) {
                if (actorId != null || sessionId != null) throw new IllegalArgumentException("SYSTEM has no invented actor/session ID");
                text(executionReference, "SYSTEM execution reference");
            } else {
                positive(actorId, "actorId");
                positive(sessionId, "sessionId");
                if (sourceAppId == null) throw new IllegalArgumentException("human execution requires genuine App context");
            }
        }
        public static Execution from(SecurityContext context) {
            var type = context.actor().actorType();
            if (type != PrincipalType.SYS_USER && type != PrincipalType.CUSTOMER && type != PrincipalType.SYSTEM)
                throw new IllegalArgumentException("file storage execution actor unsupported");
            if (type != PrincipalType.SYSTEM && context.authMethod() != AuthenticationMethod.BEARER)
                throw new IllegalArgumentException("file storage requires an interactive session");
            return new Execution(context.tenantId(), context.appId(), FileActorType.valueOf(type.name()),
                    context.actor().actorId(), context.sessionId(), context.executionReference());
        }
        public static Execution system(Long tenantId, Long appId, String executionReference) {
            positive(appId, "sourceAppId");
            return new Execution(tenantId, appId, FileActorType.SYSTEM, null, null, executionReference);
        }
        public static Execution platform(Long tenantId, String executionReference) {
            return new Execution(tenantId, null, FileActorType.SYSTEM, null, null, executionReference);
        }
    }

    public record Dispatch(Identity identity, Target target, UUID token) {
        public Dispatch { Objects.requireNonNull(identity); Objects.requireNonNull(target); Objects.requireNonNull(token); }
    }
    public record Cleanup(Identity identity, Target target, UUID token, Long claimJobId, Long executionJobId) {
        public Cleanup { Objects.requireNonNull(identity); Objects.requireNonNull(target); Objects.requireNonNull(token); positive(claimJobId, "cleanup claim jobId"); positive(executionJobId, "actual cleanup execution jobId"); }
    }

    private static void positive(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " must be positive");
    }
    private static void text(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " required");
    }
}
