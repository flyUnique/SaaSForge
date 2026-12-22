package io.saasforge.scheduledtask.adapter.asynctask;

import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobLocalExecutionService;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSchedulerType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerRecord;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerStatus;
import io.saasforge.scheduledtask.core.model.ScheduledTaskTriggerType;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Exercises the real cross-module Hook, not a notification counter. JDBC rows are controlled projections. */
class ScheduledTaskLocalCompletionTransactionTest {
    private static final Instant NOW = Instant.parse("2026-10-17T01:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private JdbcTemplate jdbc;
    private TransactionalAsyncJobLocalExecutionService completions;
    private boolean failTriggerSave;

    @BeforeEach
    void setUp() {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:scheduled-completion-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("create table task_projection(status varchar(32), attempt int, version_no bigint)");
        jdbc.update("insert into task_projection values('RUNNING', 1, 1)");
        jdbc.execute("create table trigger_projection(status varchar(32))");
        jdbc.update("insert into trigger_projection values('RUNNING')");
        var jobs = mock(AsyncJobRepository.class);
        when(jobs.findByIdForUpdate(7L, 42L, 9001L)).thenAnswer(call -> Optional.of(job()));
        when(jobs.updateIfVersionMatches(any(), anyLong())).thenAnswer(call -> {
            AsyncJob job = call.getArgument(0);
            return jdbc.update("update task_projection set status=?, version_no=? where version_no=?",
                    job.status().name(), job.versionNo(), call.getArgument(1)) == 1;
        });
        var records = mock(ScheduledTaskTriggerRecordRepository.class);
        when(records.findRunningByAsyncJobId(7L, 42L, 9001L)).thenAnswer(call ->
                "RUNNING".equals(status("trigger_projection")) ? List.of(record()) : List.of());
        when(records.updateIfVersionMatches(any(), anyLong())).thenAnswer(call -> {
            ScheduledTaskTriggerRecord record = call.getArgument(0);
            jdbc.update("update trigger_projection set status=?", record.status().name());
            if (failTriggerSave) { throw new IllegalStateException("trigger save failed"); }
            return true;
        });
        var processor = new AsyncJobResultWritebackProcessor(jobs, List.of(), new AsyncJobResultTransitionService(
                CLOCK, Duration.ofSeconds(1), new AsyncHookDispatcher(List.of(new ScheduledTaskAsyncJobHook(records, CLOCK)))));
        completions = new TransactionalAsyncJobLocalExecutionService(processor, CLOCK,
                new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
    }

    @Test
    void realScheduledTaskHookFailureRollsBackBothRowsAndAllowsTheNextAttemptToComplete() {
        var first = completions.prepare(7L, 42L, 9001L, "inv-1");
        failTriggerSave = true;
        assertThat(completions.complete(first, AsyncJobResult.success(Map.of("done", true))).status())
                .isEqualTo(AsyncJobStatus.WAITING_RETRY);
        assertThat(status("task_projection")).isEqualTo("WAITING_RETRY");
        assertThat(status("trigger_projection")).isEqualTo("RUNNING");
        assertThatThrownBy(() -> completions.complete(first, AsyncJobResult.success(Map.of())))
                .isInstanceOf(io.saasforge.asynctask.core.AsyncJobWritebackException.class);
        jdbc.update("update task_projection set status='RUNNING', attempt=2");
        failTriggerSave = false;
        var next = completions.prepare(7L, 42L, 9001L, "inv-2");
        completions.complete(next, AsyncJobResult.success(Map.of("done", true)));
        assertThat(status("task_projection")).isEqualTo("SUCCEEDED");
        assertThat(status("trigger_projection")).isEqualTo("SUCCEEDED");
        assertThatThrownBy(() -> completions.complete(next, AsyncJobResult.success(Map.of())))
                .isInstanceOf(io.saasforge.asynctask.core.AsyncJobWritebackException.class);
    }

    private AsyncJob job() {
        Map<String, Object> row = jdbc.queryForMap("select * from task_projection");
        int attempt = ((Number) row.get("ATTEMPT")).intValue();
        return AsyncJob.rehydrate(7L, 42L, 9001L, AsyncJobRequester.system(), "scheduled.execution", "scheduled_task", "1",
                Map.of(), 3, null, AsyncJobTriggerMode.SCHEDULED, 0, NOW.plusSeconds(60), null, NOW.minusSeconds(30),
                List.of(AsyncJobStep.succeeded("prepare-cloud-function-" + attempt + "-1",
                        Map.of("invocationCode", "inv-" + attempt))),
                AsyncJobStatus.valueOf((String) row.get("STATUS")), attempt, 0, "", Map.of(), null,
                NOW.minusSeconds(30), NOW.minusSeconds(20), null, NOW, ((Number) row.get("VERSION_NO")).longValue());
    }

    private ScheduledTaskTriggerRecord record() {
        return ScheduledTaskTriggerRecord.rehydrate(1L, 7L, 42L, 2L, 3L, ScheduledTaskSchedulerType.MANUAL,
                ScheduledTaskExecutionMode.ASYNC_JOB, ScheduledTaskTriggerType.MANUAL, NOW, NOW, "node", "fire", "trace",
                ScheduledTaskTriggerStatus.RUNNING, 9001L, Map.of(), null, null, null, NOW, NOW, 0, ExecutionScope.APP);
    }

    private String status(String table) {
        return jdbc.queryForObject("select status from " + table, String.class);
    }
}
