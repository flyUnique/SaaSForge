package io.saasforge.ai.adapter.persistence.mybatis;

import io.saasforge.ai.core.AiInvocationAttemptStatus;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MybatisPlusAiInvocationDebugRepositoryTest {
    @Test
    void requiresExactlyOneRunningAttemptToComplete() {
        var attempts = mock(AiInvocationAttemptMapper.class);
        var repository = new MybatisPlusAiInvocationDebugRepository(
                mock(AiInvocationDebugSnapshotMapper.class), attempts);
        Instant finished = Instant.parse("2026-10-01T00:00:00Z");
        when(attempts.finish(11L, 22L, 33L, 1, "SUCCEEDED", null, null, "{}", finished)).thenReturn(0);
        assertThatThrownBy(() -> repository.finishAttempt(11L, 22L, 33L, 1,
                AiInvocationAttemptStatus.SUCCEEDED, null, null, "{}", finished))
                .isInstanceOf(IllegalStateException.class);
    }
}
