package io.saasforge.reporting.application.release;

import java.time.Instant;
import java.util.Objects;

public record ReportNativeWithdrawal(Long appId, Long versionId, Long withdrawnBy, Instant withdrawnAt, String reason) {
    public ReportNativeWithdrawal {
        ReportNativeActionRules.positive(appId, "appId");
        ReportNativeActionRules.positive(versionId, "versionId");
        ReportNativeActionRules.positive(withdrawnBy, "withdrawnBy");
        Objects.requireNonNull(withdrawnAt, "withdrawnAt");
        if (reason == null || reason.isBlank() || reason.length() > 1000) throw new IllegalArgumentException("withdrawal reason required");
        reason = reason.strip();
    }
}
