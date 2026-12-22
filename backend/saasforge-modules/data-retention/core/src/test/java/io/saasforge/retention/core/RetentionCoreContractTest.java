package io.saasforge.retention.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

class RetentionCoreContractTest {

    @Test
    void cleanupContractOnlyAllowsDeletion() {
        assertThat(RetentionAction.values()).extracting(Enum::name).containsExactly("DELETE");
    }

    @Test
    void cleanupOutcomesDoNotExposeBodyErasureCounters() {
        assertThat(RetentionMutationResult.class.getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName).containsExactly("deletedCount");
        assertThat(RetentionRunSummary.class.getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName).doesNotContain("redactedCount");
        assertThat(RetentionTargetSummary.class.getRecordComponents())
                .extracting(java.lang.reflect.RecordComponent::getName).doesNotContain("redactedCount");
    }

    @Test
    void policyRejectsDeleteAgeBelowItsMinimum() {
        assertThatThrownBy(() -> new RetentionPolicyView(
                "audit-log-security",
                100,
                RetentionAction.DELETE,
                Duration.ofDays(365),
                Duration.ofDays(730),
                false
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("defaultAge must not be less than minimumAge");
    }

    @Test
    void candidateBatchFreezesCandidatesAndCarriesStableCursor() {
        Instant eligibleAt = Instant.parse("2026-01-01T00:00:00Z");
        RetentionCandidate candidate = new RetentionCandidate(9L, RetentionAction.DELETE, eligibleAt);
        RetentionCandidateBatch batch = new RetentionCandidateBatch(
                List.of(candidate),
                new RetentionCursor(eligibleAt, 9L),
                false
        );

        assertThat(batch.candidates()).containsExactly(candidate);
        assertThat(batch.nextCursor()).isEqualTo(new RetentionCursor(eligibleAt, 9L));
    }

    @Test
    void candidateBatchDefensivelyCopiesCandidates() {
        Instant eligibleAt = Instant.parse("2026-01-01T00:00:00Z");
        List<RetentionCandidate> mutable = new java.util.ArrayList<>();
        mutable.add(new RetentionCandidate(9L, RetentionAction.DELETE, eligibleAt));

        RetentionCandidateBatch batch = new RetentionCandidateBatch(mutable, null, false);
        mutable.clear();

        assertThat(batch.candidates()).hasSize(1);
        assertThatThrownBy(() -> batch.candidates().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
