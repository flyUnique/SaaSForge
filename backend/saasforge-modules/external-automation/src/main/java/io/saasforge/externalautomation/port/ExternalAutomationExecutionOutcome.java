package io.saasforge.externalautomation.port;

public enum ExternalAutomationExecutionOutcome {
    VERIFIED,
    SUCCEEDED,
    PARTIAL_SUCCEEDED,
    MFA_REQUIRED,
    CAPTCHA_REQUIRED,
    AUTHENTICATION_FAILED,
    RETRYABLE_FAILURE,
    PERMANENT_FAILURE,
    MANUAL_REQUIRED
}
