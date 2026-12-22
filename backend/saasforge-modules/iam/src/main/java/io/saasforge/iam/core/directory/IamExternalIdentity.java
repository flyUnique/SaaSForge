package io.saasforge.iam.core.directory;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Instant;
import java.util.Objects;

public record IamExternalIdentity(Long identityId, Long tenantId, DirectorySourceKey sourceKey, String externalUuid,
        Long userId, String dingUserId, String unionId, String reportedUpdateTime, Status status, Mode mode,
        Long lastSyncRunId, MetadataMaintenanceActor boundBy, Instant boundAt, Long unboundBy, Instant unboundAt,
        MetadataMaintenanceActor createdBy, MetadataMaintenanceActor updatedBy,
        Instant createdAt, Instant updatedAt, long versionNo, long authenticationVersion) {
    public enum Status { ACTIVE, INACTIVE }
    public enum Mode { DIRECTORY_MANAGED, AUTHENTICATION_ONLY }

    public IamExternalIdentity {
        Objects.requireNonNull(sourceKey, "sourceKey");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(updatedBy, "updatedBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (identityId == null || identityId <= 0 || tenantId == null || tenantId <= 0
                || !ExternalIdentityCoordinates.validExternalUuid(externalUuid)
                || authenticationVersion < 0 || versionNo < 0 || updatedAt.isBefore(createdAt)
                || userId != null && (userId <= 0 || boundBy == null || boundAt == null)
                || lastSyncRunId != null && lastSyncRunId <= 0
                || (unboundBy == null) != (unboundAt == null) || unboundBy != null && unboundBy <= 0) {
            throw new IllegalArgumentException("External identity coordinates, binding or maintenance are invalid");
        }
    }

    public static IamExternalIdentity observed(Long id, Long tenantId, DirectorySourceKey key, DirectoryUserSnapshot snapshot,
            Long userId, Long runId, MetadataMaintenanceActor actor, Instant now) {
        return new IamExternalIdentity(id, tenantId, key, snapshot.uuid(), userId, snapshot.dingUserId(), snapshot.unionId(),
                snapshot.reportedUpdateTime(), snapshot.departed() ? Status.INACTIVE : Status.ACTIVE,
                userId == null ? Mode.AUTHENTICATION_ONLY : Mode.DIRECTORY_MANAGED, runId,
                userId == null ? null : actor, userId == null ? null : now, null, null,
                actor, actor, now, now, 0L, 0L);
    }

    public IamExternalIdentity synchronize(DirectoryUserSnapshot snapshot, Long runId,
            MetadataMaintenanceActor actor, Instant now) {
        Status nextStatus = snapshot.departed() ? Status.INACTIVE : Status.ACTIVE;
        if (!externalUuid.equals(snapshot.uuid())) {
            throw new IllegalArgumentException("External identity cannot change UUID");
        }
        if (Objects.equals(dingUserId, snapshot.dingUserId()) && Objects.equals(unionId, snapshot.unionId())
                && Objects.equals(reportedUpdateTime, snapshot.reportedUpdateTime()) && status == nextStatus
                && Objects.equals(lastSyncRunId, runId)) {
            return this;
        }
        return new IamExternalIdentity(identityId, tenantId, sourceKey, externalUuid, userId, snapshot.dingUserId(),
                snapshot.unionId(), snapshot.reportedUpdateTime(), nextStatus, mode, runId, boundBy, boundAt,
                unboundBy, unboundAt, createdBy, actor, createdAt, now, Math.incrementExact(versionNo),
                status == nextStatus ? authenticationVersion : Math.incrementExact(authenticationVersion));
    }

    public IamExternalIdentity bind(Long localUserId, MetadataMaintenanceActor actor, Instant now) {
        if (userId != null || status != Status.ACTIVE) {
            throw new IllegalArgumentException("Identity must be active and unbound");
        }
        return new IamExternalIdentity(identityId, tenantId, sourceKey, externalUuid, localUserId, dingUserId, unionId,
                reportedUpdateTime, status, Mode.AUTHENTICATION_ONLY, lastSyncRunId, actor, now,
                unboundBy, unboundAt, createdBy, actor, createdAt, now, Math.incrementExact(versionNo), Math.incrementExact(authenticationVersion));
    }

    public IamExternalIdentity unbind(Long operatorId, MetadataMaintenanceActor actor, Instant now) {
        if (userId == null) {
            return this;
        }
        return new IamExternalIdentity(identityId, tenantId, sourceKey, externalUuid, null, dingUserId, unionId,
                reportedUpdateTime, status, mode, lastSyncRunId, boundBy, boundAt, operatorId, now,
                createdBy, actor, createdAt, now, Math.incrementExact(versionNo), Math.incrementExact(authenticationVersion));
    }
}
