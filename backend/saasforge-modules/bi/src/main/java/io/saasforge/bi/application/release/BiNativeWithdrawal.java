package io.saasforge.bi.application.release;

import io.saasforge.bi.domain.version.BiContractSupport;

import java.time.Instant;
import java.util.Objects;

/** Immutable withdrawal fact, separate from the original publication actor. */
public record BiNativeWithdrawal(Long appId, BiPublicationKind kind, Long versionId,
        Long withdrawnBy, Instant withdrawnAt, String reason) {
    public BiNativeWithdrawal {
        BiContractSupport.requirePositive(appId, "appId");
        Objects.requireNonNull(kind, "kind");
        BiContractSupport.requirePositive(versionId, "versionId");
        BiContractSupport.requirePositive(withdrawnBy, "withdrawnBy");
        Objects.requireNonNull(withdrawnAt, "withdrawnAt");
        if (reason == null || reason.isBlank() || reason.length() > 1000) throw new IllegalArgumentException("withdrawal reason required");
        reason = reason.strip();
    }
}
