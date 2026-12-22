package io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduledTaskTriggerRecordEntityConverterTest {

    @Test
    void convertsNodeAndFireInstanceKeyRoundTrip() {
        Instant now = Instant.parse("2026-07-22T04:00:00Z");
        ScheduledTaskTriggerRecord record = ScheduledTaskTriggerRecord.rehydrate(501L,
                2L,
                1L,
                101L,
                201L,
                ScheduledTaskSchedulerType.SPRING,
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskTriggerType.CRON,
                now,
                now.plusMillis(20),
                "admin-node-1",
                "admin-node-1",
                "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                ScheduledTaskTriggerStatus.RUNNING,
                901L,
                Map.of("asyncJobId", 901L),
                null,
                null,
                null,
                now,
                now.plusMillis(20),
                2,
                io.saasforge.security.ExecutionScope.APP);
        ScheduledTaskTriggerRecordEntityConverter converter = new ScheduledTaskTriggerRecordEntityConverter(new tools.jackson.databind.json.JsonMapper());

        ScheduledTaskTriggerRecordEntity entity = converter.toEntity(record);
        ScheduledTaskTriggerRecord restored = converter.toDomain(entity);

        assertThat(entity.getNodeId()).isEqualTo("admin-node-1");
        assertThat(entity.getFireInstanceKey()).isEqualTo("admin-node-1");
        assertThat(entity.getTraceId()).isEqualTo("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertThat(restored.nodeId()).isEqualTo("admin-node-1");
        assertThat(restored.fireInstanceKey()).isEqualTo("admin-node-1");
        assertThat(restored.traceId()).isEqualTo("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertThat(restored.asyncJobId()).isEqualTo(901L);
    }
}
