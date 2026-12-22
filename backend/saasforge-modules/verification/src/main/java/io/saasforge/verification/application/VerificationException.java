package io.saasforge.verification.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.verification.domain.VerificationChannel;

public final class VerificationException extends ApplicationException {

    public VerificationException(ErrorType errorType, String errorCode, String message) {
        super(errorType, errorCode, message);
    }

    public VerificationException(ErrorType errorType, String errorCode, String message, Throwable cause) {
        super(errorType, errorCode, message, cause);
    }

    public static VerificationException invalidGrant() {
        return new VerificationException(
                ErrorType.UNAUTHORIZED,
                "VERIFICATION_GRANT_INVALID",
                "verification grant is invalid"
        );
    }

    public static VerificationException grantSecretMissing() {
        return new VerificationException(
                ErrorType.INTERNAL,
                "VERIFICATION_GRANT_SECRET_MISSING",
                "verification grant secret is missing"
        );
    }

    public static VerificationException codeSecretMissing() {
        return new VerificationException(
                ErrorType.INTERNAL,
                "VERIFICATION_CODE_SECRET_MISSING",
                "verification code secret is missing"
        );
    }

    public static VerificationException forbidden() {
        return new VerificationException(
                ErrorType.FORBIDDEN,
                "VERIFICATION_FORBIDDEN",
                "verification operation is forbidden"
        );
    }

    public static VerificationException grantForbidden() {
        return new VerificationException(
                ErrorType.FORBIDDEN,
                "VERIFICATION_GRANT_FORBIDDEN",
                "verification grant is forbidden"
        );
    }

    public static VerificationException purposePolicyNotRegistered() {
        return new VerificationException(
                ErrorType.BAD_REQUEST,
                "VERIFICATION_PURPOSE_POLICY_NOT_REGISTERED",
                "verification purpose policy is not registered"
        );
    }

    public static VerificationException purposePolicyInvalid(String message) {
        return new VerificationException(
                ErrorType.INTERNAL,
                "VERIFICATION_PURPOSE_POLICY_INVALID",
                message
        );
    }

    public static VerificationException notFound() {
        return new VerificationException(
                ErrorType.NOT_FOUND,
                "VERIFICATION_NOT_FOUND",
                "verification challenge is not found"
        );
    }

    public static VerificationException codeInvalid() {
        return new VerificationException(
                ErrorType.BAD_REQUEST,
                "VERIFICATION_CODE_INVALID",
                "verification code is invalid"
        );
    }

    public static VerificationException challengeLocked() {
        return new VerificationException(
                ErrorType.BUSINESS,
                "VERIFICATION_CHALLENGE_LOCKED",
                "verification challenge is locked"
        );
    }

    public static VerificationException challengeExpired() {
        return new VerificationException(
                ErrorType.BUSINESS,
                "VERIFICATION_CHALLENGE_EXPIRED",
                "verification challenge is expired"
        );
    }

    public static VerificationException sendFailed(VerificationChannel channel) {
        return switch (channel) {
            case SMS -> new VerificationException(
                    ErrorType.BUSINESS,
                    "VERIFICATION_SMS_SEND_FAILED",
                    "verification sms send failed"
            );
            case EMAIL -> new VerificationException(
                    ErrorType.BUSINESS,
                    "VERIFICATION_EMAIL_SEND_FAILED",
                    "verification email send failed"
            );
        };
    }

    public static VerificationException sendLimitExceeded(VerificationChannel channel) {
        return switch (channel) {
            case SMS -> new VerificationException(
                    ErrorType.BUSINESS,
                    "VERIFICATION_SMS_SEND_LIMIT_EXCEEDED",
                    "sms send limit exceeded"
            );
            case EMAIL -> new VerificationException(
                    ErrorType.BUSINESS,
                    "VERIFICATION_EMAIL_SEND_LIMIT_EXCEEDED",
                    "email send limit exceeded"
            );
        };
    }

    public static VerificationException activeChallengeExists() {
        return new VerificationException(
                ErrorType.CONFLICT,
                "VERIFICATION_ACTIVE_CHALLENGE_EXISTS",
                "active verification challenge already exists"
        );
    }

    public static VerificationException alreadyConsumed() {
        return new VerificationException(
                ErrorType.CONFLICT,
                "VERIFICATION_ALREADY_CONSUMED",
                "verification challenge is already consumed"
        );
    }

    public static VerificationException phoneInvalid() {
        return new VerificationException(
                ErrorType.BAD_REQUEST,
                "VERIFICATION_PHONE_INVALID",
                "verification phone number is invalid"
        );
    }

    public static VerificationException emailInvalid() {
        return new VerificationException(
                ErrorType.BAD_REQUEST,
                "VERIFICATION_EMAIL_INVALID",
                "verification email address is invalid"
        );
    }
}
