package io.saasforge.authsession.domain;

public enum RefreshTokenStatus {
    ACTIVE,
    ROTATED,
    REVOKED,
    EXPIRED,
    REUSED
}
