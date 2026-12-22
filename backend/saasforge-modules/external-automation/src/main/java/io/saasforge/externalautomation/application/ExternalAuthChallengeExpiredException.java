package io.saasforge.externalautomation.application;

import io.saasforge.error.ErrorType;

/** Expiry cleanup commits even when the interactive request reports that its challenge has expired. */
public final class ExternalAuthChallengeExpiredException extends ExternalAutomationException {
    public ExternalAuthChallengeExpiredException() {
        super(ErrorType.BUSINESS, "EXTERNAL_AUTH_CHALLENGE_EXPIRED", "external auth challenge has expired");
    }
}
