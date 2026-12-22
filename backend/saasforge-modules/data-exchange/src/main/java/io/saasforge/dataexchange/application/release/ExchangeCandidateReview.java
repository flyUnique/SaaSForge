package io.saasforge.dataexchange.application.release;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.VersionAudit;

import java.time.Instant;
import java.util.Objects;

/** One immutable submission and one actual decision, independent from native runtime publication. */
public record ExchangeCandidateReview(
        ExchangeCandidateRef ref,
        String contentDigest,
        String bindingDigest,
        VersionAudit originAudit,
        @JsonSerialize(using = ToStringSerializer.class) Long submittedBy,
        Instant submittedAt,
        Decision decision
) {
    public ExchangeCandidateReview {
        Objects.requireNonNull(ref, "ref");
        ExchangeContentDigest.requireLowercaseSha256(contentDigest, "contentDigest");
        ExchangeContentDigest.requireLowercaseSha256(bindingDigest, "bindingDigest");
        Objects.requireNonNull(originAudit, "originAudit").requireStatus(ExchangeVersionStatus.SEALED);
        ExchangeCandidateRef.positive(submittedBy, "submittedBy");
        Objects.requireNonNull(submittedAt, "submittedAt");
        if (submittedAt.isBefore(originAudit.createdAt())) throw new IllegalArgumentException("EXCHANGE_CANDIDATE_TIME_INVALID");
        if (decision != null) {
            if (decision.reviewedAt().isBefore(submittedAt)) throw new IllegalArgumentException("EXCHANGE_CANDIDATE_TIME_INVALID");
            if (decision.authority() == Authority.ORDINARY) {
                originAudit.submit(submittedBy, submittedAt).requireDifferentReviewer(decision.reviewedBy());
            }
        }
    }

    public static ExchangeCandidateReview submitted(ExchangeCandidateRef ref, String contentDigest, String bindingDigest,
                                                    VersionAudit originAudit, Long actorId, Instant now) {
        return new ExchangeCandidateReview(ref, contentDigest, bindingDigest, originAudit, actorId, now, null);
    }

    public ExchangeCandidateReview decide(Long actorId, Instant now, Outcome outcome, Authority authority, String reason) {
        if (decision != null) throw new IllegalStateException("EXCHANGE_CANDIDATE_ALREADY_DECIDED");
        return new ExchangeCandidateReview(ref, contentDigest, bindingDigest, originAudit, submittedBy, submittedAt,
                new Decision(outcome, actorId, now, authority, reason));
    }

    public void requireSubject(ExchangeCandidateRef expectedRef, String expectedContentDigest, String expectedBindingDigest,
                               VersionAudit expectedOriginAudit) {
        if (!ref.equals(expectedRef) || !contentDigest.equals(expectedContentDigest) || !bindingDigest.equals(expectedBindingDigest)
                || !originAudit.equals(expectedOriginAudit)) {
            throw new IllegalStateException("EXCHANGE_CANDIDATE_REVIEW_SUBJECT_CHANGED");
        }
    }

    public VersionAudit publishedAudit() {
        if (decision == null || decision.outcome() != Outcome.APPROVED) {
            throw new IllegalStateException("EXCHANGE_CANDIDATE_APPROVAL_REQUIRED");
        }
        var submitted = originAudit.submit(submittedBy, submittedAt);
        return decision.authority() == Authority.ORDINARY
                ? submitted.approve(decision.reviewedBy(), decision.reviewedAt())
                : submitted.approveByPrivilegedReviewer(decision.reviewedBy(), decision.reviewedAt());
    }

    public enum Outcome { APPROVED, REJECTED }
    public enum Authority { ORDINARY, SUPER_ADMIN_OVERRIDE }

    /** Authority is resolved by the owned service from the current trusted operator. */
    public record Decision(Outcome outcome, @JsonSerialize(using = ToStringSerializer.class) Long reviewedBy,
                           Instant reviewedAt, Authority authority, String reason) {
        public Decision {
            Objects.requireNonNull(outcome, "outcome");
            ExchangeCandidateRef.positive(reviewedBy, "reviewedBy");
            Objects.requireNonNull(reviewedAt, "reviewedAt");
            Objects.requireNonNull(authority, "authority");
            if (reason != null) {
                reason = reason.trim();
                if (reason.isEmpty()) reason = null;
                else if (reason.length() > 2000) throw new IllegalArgumentException("EXCHANGE_CANDIDATE_REVIEW_REASON_INVALID");
            }
            if (authority == Authority.SUPER_ADMIN_OVERRIDE && reason == null) {
                throw new IllegalArgumentException("EXCHANGE_CANDIDATE_OVERRIDE_REASON_REQUIRED");
            }
        }
    }
}
