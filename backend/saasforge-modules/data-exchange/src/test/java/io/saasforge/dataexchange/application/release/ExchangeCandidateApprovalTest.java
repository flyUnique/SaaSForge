package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.domain.common.VersionAudit;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeInstallationReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangeCandidateApprovalTest {
    private final Instant createdAt = Instant.parse("2026-10-04T04:00:00Z");
    private final Instant submittedAt = createdAt.plusSeconds(1);
    private final Instant decidedAt = submittedAt.plusSeconds(1);
    private final VersionAudit origin = VersionAudit.created(701L, createdAt).edit(702L);

    @ParameterizedTest
    @EnumSource(ExchangeResourceType.class)
    void ordinaryDecisionExcludesCreatorLastEditorAndSubmitterForEveryResource(ExchangeResourceType type) {
        var review = submitted(type, new NativeMetadataOwner(MetadataScope.APP, 1L, null));
        for (Long participant : new Long[]{701L, 702L, 703L}) {
            assertThatThrownBy(() -> review.decide(participant, decidedAt, ExchangeCandidateReview.Outcome.APPROVED,
                    ExchangeCandidateReview.Authority.ORDINARY, null)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> review.decide(participant, decidedAt, ExchangeCandidateReview.Outcome.REJECTED,
                    ExchangeCandidateReview.Authority.ORDINARY, null)).isInstanceOf(IllegalStateException.class);
        }
        var approved = review.decide(704L, decidedAt, ExchangeCandidateReview.Outcome.APPROVED,
                ExchangeCandidateReview.Authority.ORDINARY, "Reviewed target SQL and bindings");
        assertThat(approved.decision().reviewedBy()).isEqualTo(704L);
        assertThat(approved.publishedAudit()).isEqualTo(origin.submit(703L, submittedAt).approve(704L, decidedAt));
        assertThat(review.decision()).isNull();
        assertThatThrownBy(() -> approved.decide(705L, decidedAt, ExchangeCandidateReview.Outcome.APPROVED,
                ExchangeCandidateReview.Authority.ORDINARY, null)).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @EnumSource(ExchangeResourceType.class)
    void controlledExceptionRecordsActualReviewerAndReasonInsteadOfInventingAnIdentity(ExchangeResourceType type) {
        var review = submitted(type, new NativeMetadataOwner(MetadataScope.TENANT, 2L, 801L));
        assertThatThrownBy(() -> review.decide(703L, decidedAt, ExchangeCandidateReview.Outcome.APPROVED,
                ExchangeCandidateReview.Authority.SUPER_ADMIN_OVERRIDE, " ")).isInstanceOf(IllegalArgumentException.class);
        var approved = review.decide(703L, decidedAt, ExchangeCandidateReview.Outcome.APPROVED,
                ExchangeCandidateReview.Authority.SUPER_ADMIN_OVERRIDE, "Controlled installation after target verification");
        assertThat(approved.decision().reviewedBy()).isEqualTo(703L);
        assertThat(approved.decision().authority()).isEqualTo(ExchangeCandidateReview.Authority.SUPER_ADMIN_OVERRIDE);
        assertThat(approved.decision().reason()).isEqualTo("Controlled installation after target verification");
        assertThat(approved.publishedAudit().approvedBy()).isEqualTo(703L);
        assertThat(approved.publishedAudit().submittedBy()).isEqualTo(703L);
        assertThat(approved.ref().owner()).isEqualTo(new NativeMetadataOwner(MetadataScope.TENANT, 2L, 801L));
    }

    @ParameterizedTest
    @EnumSource(ExchangeResourceType.class)
    void anyCandidateOwnerContentOrFullBindingChangeInvalidatesTheDecision(ExchangeResourceType type) {
        var review = submitted(type, new NativeMetadataOwner(MetadataScope.APP, 1L, null))
                .decide(704L, decidedAt, ExchangeCandidateReview.Outcome.APPROVED, ExchangeCandidateReview.Authority.ORDINARY, null);
        review.requireSubject(review.ref(), "a".repeat(64), "b".repeat(64), origin);
        assertThatThrownBy(() -> review.requireSubject(review.ref(), "c".repeat(64), "b".repeat(64), origin))
                .isInstanceOf(IllegalStateException.class);
        // Includes target file/Query/configuration revisions in the immutable binding digest.
        assertThatThrownBy(() -> review.requireSubject(review.ref(), "a".repeat(64), "c".repeat(64), origin))
                .isInstanceOf(IllegalStateException.class);
        var otherOwner = new ExchangeCandidateRef(new NativeMetadataOwner(MetadataScope.APP, 2L, null), type, 101L, 111L, new NativeInstallationReference(901L, 3, "d".repeat(64)), 802L, "source");
        assertThatThrownBy(() -> review.requireSubject(otherOwner, "a".repeat(64), "b".repeat(64), origin))
                .isInstanceOf(IllegalStateException.class);
        var rebuilt = new ExchangeCandidateRef(review.ref().owner(), type, 101L, 112L, new NativeInstallationReference(901L, 3, "d".repeat(64)), 802L, "source");
        assertThatThrownBy(() -> review.requireSubject(rebuilt, "a".repeat(64), "b".repeat(64), origin))
                .isInstanceOf(IllegalStateException.class);
        var otherPlan = new ExchangeCandidateRef(review.ref().owner(), type, 101L, 111L,
                new NativeInstallationReference(901L, 4, "d".repeat(64)), 802L, "source");
        assertThatThrownBy(() -> review.requireSubject(otherPlan, "a".repeat(64), "b".repeat(64), origin))
                .isInstanceOf(IllegalStateException.class);
        var otherMaterial = new ExchangeCandidateRef(review.ref().owner(), type, 101L, 111L,
                new NativeInstallationReference(901L, 3, "e".repeat(64)), 802L, "source");
        assertThatThrownBy(() -> review.requireSubject(otherMaterial, "a".repeat(64), "b".repeat(64), origin))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> review.requireSubject(review.ref(), "a".repeat(64), "b".repeat(64), origin.edit(706L)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectionAndInvalidChronologyNeverBecomePublicationFacts() {
        var review = submitted(ExchangeResourceType.TEMPLATE, new NativeMetadataOwner(MetadataScope.APP, 1L, null));
        var rejected = review.decide(704L, decidedAt, ExchangeCandidateReview.Outcome.REJECTED,
                ExchangeCandidateReview.Authority.ORDINARY, "Target handler unavailable");
        assertThatThrownBy(rejected::publishedAudit).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(review::publishedAudit).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> review.decide(704L, createdAt, ExchangeCandidateReview.Outcome.APPROVED,
                ExchangeCandidateReview.Authority.ORDINARY, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExchangeCandidateReview.submitted(review.ref(), review.contentDigest(), review.bindingDigest(),
                origin.submit(703L, submittedAt), 703L, submittedAt)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExchangeCandidateRef(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null),
                ExchangeResourceType.QUERY, 101L, 111L, new NativeInstallationReference(901L, 3, "d".repeat(64)), 802L, "query")).isInstanceOf(IllegalArgumentException.class);
    }

    private ExchangeCandidateReview submitted(ExchangeResourceType type, NativeMetadataOwner owner) {
        return ExchangeCandidateReview.submitted(new ExchangeCandidateRef(owner, type, 101L, 111L, new NativeInstallationReference(901L, 3, "d".repeat(64)), 802L, "source"),
                "a".repeat(64), "b".repeat(64), origin, 703L, submittedAt);
    }
}
