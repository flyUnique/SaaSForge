package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExchangeVersionWriteSupportTest {

    private static final String DIGEST = "a".repeat(64);

    @Test
    void permitsReviewDecisionsAndOnlyPublishedVersionArchival() {
        assertAllowed(ExchangeVersionStatus.PENDING_REVIEW, ExchangeVersionStatus.REJECTED);
        assertAllowed(ExchangeVersionStatus.PUBLISHED, ExchangeVersionStatus.ARCHIVED);
        assertThatThrownBy(() -> ExchangeVersionWriteSupport.requireTransition(
                ExchangeVersionStatus.REJECTED,
                ExchangeVersionStatus.ARCHIVED,
                DIGEST,
                DIGEST
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not allowed");
    }

    @Test
    void rejectsPublishingDirectlyFromDraft() {
        assertThatThrownBy(() -> ExchangeVersionWriteSupport.requireTransition(
                ExchangeVersionStatus.DRAFT,
                ExchangeVersionStatus.PUBLISHED,
                DIGEST,
                DIGEST
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not allowed");
    }

    @Test
    void permitsOnlyMonotonicArchivedExecutionPolicyTightening() {
        assertThatCode(() -> ExchangeVersionWriteSupport.requireExecutionPolicyTightening(
                "SUPERSEDED", true, "SECURITY_REVOKED", false
        )).doesNotThrowAnyException();
        assertThatThrownBy(() -> ExchangeVersionWriteSupport.requireExecutionPolicyTightening(
                "SECURITY_REVOKED", false, "RETIRED", true
        )).isInstanceOf(IllegalArgumentException.class);
    }

    private void assertAllowed(
            ExchangeVersionStatus expectedStatus,
            ExchangeVersionStatus targetStatus
    ) {
        assertThatCode(() -> ExchangeVersionWriteSupport.requireTransition(
                expectedStatus,
                targetStatus,
                DIGEST,
                DIGEST
        )).doesNotThrowAnyException();
    }
}
