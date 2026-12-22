package io.saasforge.file.adapter.retention;

import io.saasforge.file.adapter.persistence.mybatis.FileBindingMapper;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AsyncJobFileBindingRetentionGuardTest {

    @Test
    void blocksJobsWithActiveFileBindingsForBothDeleteTargets() {
        FileBindingMapper mapper = mock(FileBindingMapper.class);
        AsyncJobFileBindingRetentionGuard guard = new AsyncJobFileBindingRetentionGuard(mapper);
        when(mapper.findActiveAsyncJobIds(7L, Set.of(10L, 11L))).thenReturn(List.of(11L));

        assertThat(guard.supports("async-job")).isTrue();
        assertThat(guard.supports("async-job-failed")).isTrue();
        assertThat(guard.blockedResourceIds(7L, Set.of(10L, 11L), Instant.EPOCH)).containsExactly(11L);
    }
}
