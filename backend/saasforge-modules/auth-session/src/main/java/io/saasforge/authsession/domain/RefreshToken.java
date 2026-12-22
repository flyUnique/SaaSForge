package io.saasforge.authsession.domain;

import java.time.Instant;
import java.util.Objects;

public record RefreshToken(
        Long id,
        Long sessionId,
        String tokenHash,
        RefreshTokenStatus status,
        Long rotationNo,
        Instant issuedAt,
        Instant expiresAt,
        Instant usedAt,
        Long replacedByTokenId,
        Instant createdAt,
        Instant updatedAt,
        Long versionNo
) {
    public RefreshToken {
        Objects.requireNonNull(sessionId, "sessionId must not be null");
        if (tokenHash == null || tokenHash.isBlank()) {
            throw new IllegalArgumentException("tokenHash must not be blank");
        }
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(rotationNo, "rotationNo must not be null");
        Objects.requireNonNull(issuedAt, "issuedAt must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        versionNo = versionNo == null ? 0L : versionNo;
    }

    public static RefreshToken issue(Long sessionId, String tokenHash, Long rotationNo, Instant now, Instant expiresAt) {
        return new RefreshToken(
                null,
                sessionId,
                tokenHash,
                RefreshTokenStatus.ACTIVE,
                rotationNo,
                now,
                expiresAt,
                null,
                null,
                now,
                now,
                0L
        );
    }

    public RefreshToken withId(Long id) {
        return new RefreshToken(
                id,
                sessionId,
                tokenHash,
                status,
                rotationNo,
                issuedAt,
                expiresAt,
                usedAt,
                replacedByTokenId,
                createdAt,
                updatedAt,
                versionNo
        );
    }

    public boolean isUsableAt(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        return status == RefreshTokenStatus.ACTIVE && expiresAt.isAfter(now);
    }

    public RefreshToken rotate(Instant now, Long replacementTokenId) {
        return new RefreshToken(
                id,
                sessionId,
                tokenHash,
                RefreshTokenStatus.ROTATED,
                rotationNo,
                issuedAt,
                expiresAt,
                now,
                replacementTokenId,
                createdAt,
                now,
                versionNo + 1
        );
    }

    public RefreshToken revoke(Instant now) {
        return new RefreshToken(
                id,
                sessionId,
                tokenHash,
                RefreshTokenStatus.REVOKED,
                rotationNo,
                issuedAt,
                expiresAt,
                usedAt,
                replacedByTokenId,
                createdAt,
                now,
                versionNo + 1
        );
    }

    public RefreshToken reuse(Instant now) {
        return new RefreshToken(
                id,
                sessionId,
                tokenHash,
                RefreshTokenStatus.REUSED,
                rotationNo,
                issuedAt,
                expiresAt,
                now,
                replacedByTokenId,
                createdAt,
                now,
                versionNo + 1
        );
    }
}
