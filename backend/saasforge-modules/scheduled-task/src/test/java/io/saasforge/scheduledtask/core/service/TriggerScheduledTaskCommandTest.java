package io.saasforge.scheduledtask.core.service;

import io.saasforge.security.ExecutionScope;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TriggerScheduledTaskCommandTest {
    @Test
    void requiresTheActualSchedulerNodeAndFireIdentity() {
        for (String missing : new String[]{null, "", " "}) {
            assertThatThrownBy(() -> new TriggerScheduledTaskCommand(1L,
                2L,
                3L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.MANUAL,
                Instant.EPOCH,
                null,
                missing,
                "test-fire",
                ScheduledTaskRequester.system(),
                ExecutionScope.APP))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new TriggerScheduledTaskCommand(1L,
                2L,
                3L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskTriggerType.MANUAL,
                Instant.EPOCH,
                null,
                "test-node",
                missing,
                ScheduledTaskRequester.system(),
                ExecutionScope.APP))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
