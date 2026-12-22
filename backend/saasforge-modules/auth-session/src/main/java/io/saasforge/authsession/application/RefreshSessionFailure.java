package io.saasforge.authsession.application;

public enum RefreshSessionFailure {
    INVALID,
    EXPIRED,
    REUSED,
    REVOKED
}
