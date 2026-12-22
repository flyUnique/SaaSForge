package io.saasforge.iam.core.user;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Instant;
import java.util.Objects;

public record IamUser(
        Long userId,
        IamUserType userType,
        String username,
        String mobile,
        String email,
        String passwordHash,
        String displayName,
        IamUserStatus status,
        boolean mfaEnabled,
        Instant lastLoginAt,
        Instant createdAt,
        Instant updatedAt,
        MetadataMaintenanceActor createdBy,
        MetadataMaintenanceActor updatedBy,
        long versionNo
) {
    public IamUser {
        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException("userId must be positive");
        }
        Objects.requireNonNull(userType, "userType");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(updatedBy, "updatedBy");
        if (username == null && mobile == null && email == null) {
            throw new IllegalArgumentException("A global user requires a login identifier");
        }
        if (passwordHash != null && passwordHash.isBlank()) {
            throw new IllegalArgumentException("passwordHash must be null or nonblank");
        }
        if (versionNo < 0 || updatedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("User maintenance version and chronology are invalid");
        }
    }

    public IamUser withStatus(IamUserStatus nextStatus, MetadataMaintenanceActor actor, Instant now) {
        return changed(mobile, email, displayName, passwordHash, Objects.requireNonNull(nextStatus), actor, now);
    }

    public IamUser withProfile(String nextMobile, String nextEmail, String nextName,
            MetadataMaintenanceActor actor, Instant now) {
        return changed(nextMobile, nextEmail, nextName, passwordHash, status, actor, now);
    }

    public IamUser withProfileAndStatus(String nextMobile, String nextEmail, String nextName,
            IamUserStatus nextStatus, MetadataMaintenanceActor actor, Instant now) {
        return changed(nextMobile, nextEmail, nextName, passwordHash, Objects.requireNonNull(nextStatus), actor, now);
    }

    public IamUser withPasswordHash(String nextHash, MetadataMaintenanceActor actor, Instant now) {
        if (nextHash == null || nextHash.isBlank()) {
            throw new IllegalArgumentException("Explicit password maintenance requires a nonblank hash");
        }
        return changed(mobile, email, displayName, nextHash, status, actor, now);
    }

    private IamUser changed(String nextMobile, String nextEmail, String nextName, String nextHash,
            IamUserStatus nextStatus, MetadataMaintenanceActor actor, Instant now) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(now, "now");
        if (Objects.equals(mobile, nextMobile) && Objects.equals(email, nextEmail)
                && Objects.equals(displayName, nextName) && Objects.equals(passwordHash, nextHash) && status == nextStatus) {
            return this;
        }
        if (now.isBefore(updatedAt)) {
            throw new IllegalArgumentException("User maintenance cannot move backwards in time");
        }
        return new IamUser(userId, userType, username, nextMobile, nextEmail, nextHash, nextName, nextStatus,
                mfaEnabled, lastLoginAt, createdAt, now, createdBy, actor, Math.incrementExact(versionNo));
    }
}
