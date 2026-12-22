package io.saasforge.asynctask.adapter.retention;

import io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisAsyncJobDeletion;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

class AsyncJobRetentionContributorTest {

    private static final Instant NOW = Instant.parse("2026-08-09T00:00:00Z");
    private static final Instant CUTOFF = Instant.parse("2026-05-11T00:00:00Z");
    private static final Long CURRENT_JOB_ID = 991L;

    private final AsyncJobMapper mapper = mock(AsyncJobMapper.class);

    @ParameterizedTest
    @CsvSource({
            "false,async-job,90",
            "true,async-job-failed,365"
    })
    void exposesLifecycleSpecificPolicies(
            boolean failed,
            String targetCode,
            long days
    ) {
        AsyncJobRetentionContributor contributor = new AsyncJobRetentionContributor(mapper,
                failed,
                io.saasforge.security.ExecutionScope.APP, mock(MybatisAsyncJobDeletion.class));

        assertThat(contributor.targetCode()).isEqualTo(targetCode);
        assertThat(contributor.policy().defaultAge()).isEqualTo(Duration.ofDays(days));
        assertThat(contributor.policy().action()).isEqualTo(RetentionAction.DELETE);
    }

    @Test
    void candidateScanUsesStableCursorAndCleanupRejectsUnsupportedAction() {
        AsyncJobRetentionContributor contributor =
                new AsyncJobRetentionContributor(mapper,
                true,
                io.saasforge.security.ExecutionScope.APP, mock(MybatisAsyncJobDeletion.class));
        Set<String> statuses = Set.of("FAILED", "TIMEOUT");
        Instant eligibleAt = CUTOFF.minusSeconds(1);
        when(mapper.findRetentionCandidates(7L,
                "APP",
                1L,
                statuses,
                CUTOFF,
                null,
                null,
                10,
                CURRENT_JOB_ID))
                .thenReturn(List.of(new AsyncJobRetentionCandidateRow(10L, eligibleAt)));
        RetentionCandidateBatch batch = contributor.findCandidates(context(), null, 10);
        assertThatThrownBy(() -> contributor.apply(context(), null, List.of(10L)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("retention action");

        assertThat(batch.nextCursor()).isEqualTo(new RetentionCursor(eligibleAt, 10L));
    }

    private static RetentionCleanupContext context() {
        return new RetentionCleanupContext(7L,
                1L,
                CURRENT_JOB_ID,
                NOW,
                CUTOFF,
                false,
                io.saasforge.retention.core.RetentionResourceScope.APP);
    }
}
