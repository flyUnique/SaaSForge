package io.saasforge.scheduledtask.adapter.retention;

import io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger.ScheduledTaskTriggerRecordMapper;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ScheduledTaskAsyncJobRetentionGuardTest {

    @Test
    void blocksJobsReferencedByTriggerRecordsForBothDeleteTargets() {
        ScheduledTaskTriggerRecordMapper mapper = mock(ScheduledTaskTriggerRecordMapper.class);
        ScheduledTaskAsyncJobRetentionGuard guard = new ScheduledTaskAsyncJobRetentionGuard(mapper);
        when(mapper.findReferencedAsyncJobIds(7L, Set.of(10L, 11L))).thenReturn(List.of(11L));

        assertThat(guard.supports("async-job")).isTrue();
        assertThat(guard.supports("async-job-failed")).isTrue();
        assertThat(guard.supports("async-job-platform")).isTrue();
        assertThat(guard.supports("async-job-failed-platform")).isTrue();
        assertThat(guard.supports("async-job-payload-platform")).isFalse();
        assertThat(guard.blockedResourceIds(7L, Set.of(10L, 11L), Instant.EPOCH)).containsExactly(11L);
    }
}
