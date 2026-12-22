package io.saasforge.verification.domain;

public enum VerificationChallengeStatus {
    PENDING,
    VERIFIED,
    CONSUMED,
    EXPIRED,
    LOCKED,
    CANCELLED
}
