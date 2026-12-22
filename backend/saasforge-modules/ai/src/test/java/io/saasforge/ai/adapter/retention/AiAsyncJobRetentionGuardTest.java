package io.saasforge.ai.adapter.retention;

import io.saasforge.ai.adapter.persistence.mybatis.AiInvocationMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AiAsyncJobRetentionGuardTest {

    @Test
    void blocksJobsStillReferencedByInvocationMetadata() {
        AiInvocationMapper mapper = mock(AiInvocationMapper.class);
        when(mapper.findReferencedAsyncJobIds(7L, Set.of(11L, 12L))).thenReturn(List.of(12L));

        Set<Long> blocked = new AiAsyncJobRetentionGuard(mapper).blockedResourceIds(
                7L, Set.of(11L, 12L), Instant.parse("2026-08-09T08:00:00Z")
        );

        assertThat(blocked).containsExactly(12L);
    }
}
