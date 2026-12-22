package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;

import java.util.Objects;

final class ExchangeVersionWriteSupport {

    private ExchangeVersionWriteSupport() {
    }

    static void requireNewDraft(ExchangeVersionStatus status) {
        if (Objects.requireNonNull(status, "status") != ExchangeVersionStatus.DRAFT) {
            throw new IllegalArgumentException("new version must be DRAFT");
        }
    }

    static void requirePublishedCodeVersion(
            ExchangeConfigSource source,
            ExchangeVersionStatus status
    ) {
        if (Objects.requireNonNull(source, "source") != ExchangeConfigSource.CODE
                || Objects.requireNonNull(status, "status") != ExchangeVersionStatus.PUBLISHED) {
            throw new IllegalArgumentException("trusted version must be published CODE configuration");
        }
    }


    static String requireExpectedDigest(String expectedContentDigest) {
        Objects.requireNonNull(expectedContentDigest, "expectedContentDigest");
        if (!expectedContentDigest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("expectedContentDigest must be a lowercase SHA-256 digest");
        }
        return expectedContentDigest;
    }

    static void requireDraftUpdate(ExchangeVersionStatus status) {
        if (Objects.requireNonNull(status, "status") != ExchangeVersionStatus.DRAFT) {
            throw new IllegalArgumentException("draft update requires DRAFT version");
        }
    }

    static void requireTransition(
            ExchangeVersionStatus expectedStatus,
            ExchangeVersionStatus targetStatus,
            String actualContentDigest,
            String expectedContentDigest
    ) {
        Objects.requireNonNull(expectedStatus, "expectedStatus");
        Objects.requireNonNull(targetStatus, "targetStatus");
        String expectedDigest = requireExpectedDigest(expectedContentDigest);
        if (!expectedDigest.equals(actualContentDigest)) {
            throw new IllegalArgumentException("transition cannot change immutable content");
        }
        if (!isAllowed(expectedStatus, targetStatus)) {
            throw new IllegalArgumentException(
                    "transition from " + expectedStatus + " to " + targetStatus + " is not allowed"
            );
        }
    }

    static void requireExecutionPolicyTightening(
            String expectedReason,
            boolean expectedPinnedExecutionAllowed,
            String targetReason,
            boolean targetPinnedExecutionAllowed
    ) {
        if (!("SUPERSEDED".equals(expectedReason) || "RETIRED".equals(expectedReason))
                || !expectedPinnedExecutionAllowed
                || !"SECURITY_REVOKED".equals(targetReason)
                || targetPinnedExecutionAllowed) {
            throw new IllegalArgumentException("execution policy must tighten to security revoked");
        }
    }

    private static boolean isAllowed(
            ExchangeVersionStatus expectedStatus,
            ExchangeVersionStatus targetStatus
    ) {
        return switch (expectedStatus) {
            case DRAFT -> targetStatus == ExchangeVersionStatus.PENDING_REVIEW;
            case PENDING_REVIEW -> targetStatus == ExchangeVersionStatus.PUBLISHED
                    || targetStatus == ExchangeVersionStatus.REJECTED;
            case PUBLISHED -> targetStatus == ExchangeVersionStatus.ARCHIVED;
            case SEALED, REJECTED, ARCHIVED -> false;
        };
    }
}
