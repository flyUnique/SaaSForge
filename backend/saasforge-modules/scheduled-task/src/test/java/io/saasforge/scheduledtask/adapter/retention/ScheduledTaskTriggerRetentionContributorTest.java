package io.saasforge.scheduledtask.adapter.retention;

import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger.ScheduledTaskTriggerRecordMapper;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ScheduledTaskTriggerRetentionContributorTest {

    private static final Instant CUTOFF = Instant.parse("2026-01-01T00:00:00Z");
    private static final Long CURRENT_JOB_ID = 991L;

    private final ScheduledTaskTriggerRecordMapper mapper = mock(ScheduledTaskTriggerRecordMapper.class);

    @ParameterizedTest
    @CsvSource({
            "false,scheduled-task-trigger,90",
            "true,scheduled-task-trigger-failed,365"
    })
    void exposesTerminalStatusPolicies(boolean failed, String targetCode, long days) {
        ScheduledTaskTriggerRetentionContributor contributor =
                new ScheduledTaskTriggerRetentionContributor(mapper, failed);

        assertThat(contributor.targetCode()).isEqualTo(targetCode);
        assertThat(contributor.policy().defaultAge()).isEqualTo(Duration.ofDays(days));
        assertThat(contributor.policy().action()).isEqualTo(RetentionAction.DELETE);
    }

    @ParameterizedTest
    @CsvSource({"false,SUCCEEDED|SKIPPED", "true,FAILED"})
    void cleanupUsesStableCursorAndExcludesCurrentRetentionJob(boolean failed, String statusesValue) {
        Set<String> statuses = Set.of(statusesValue.split("\\|"));
        ScheduledTaskTriggerRetentionContributor contributor =
                new ScheduledTaskTriggerRetentionContributor(mapper, failed);
        Instant eligibleAt = CUTOFF.minusSeconds(1);
        when(mapper.findRetentionCandidates(7L, statuses, CUTOFF, null, null, 10, CURRENT_JOB_ID))
                .thenReturn(List.of(new ScheduledTaskRetentionCandidateRow(1L, eligibleAt)));
        when(mapper.deleteTerminalBefore(7L, statuses, CUTOFF, List.of(1L, 2L), CURRENT_JOB_ID))
                .thenReturn(2);

        RetentionCandidateBatch batch = contributor.findCandidates(context(), null, 10);
        contributor.apply(context(), RetentionAction.DELETE, List.of(1L, 2L));

        assertThat(batch.nextCursor()).isEqualTo(new RetentionCursor(eligibleAt, 1L));
        verify(mapper).deleteTerminalBefore(7L, statuses, CUTOFF, List.of(1L, 2L), CURRENT_JOB_ID);
    }

    private static RetentionCleanupContext context() {
        return new RetentionCleanupContext(7L,
                1L,
                CURRENT_JOB_ID,
                CUTOFF.plus(Duration.ofDays(90)),
                CUTOFF,
                false,
                io.saasforge.retention.core.RetentionResourceScope.APP);
    }
}
