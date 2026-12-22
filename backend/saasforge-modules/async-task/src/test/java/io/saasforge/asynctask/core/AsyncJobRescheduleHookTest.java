package io.saasforge.asynctask.core;

import io.saasforge.asynctask.adapter.memory.InMemoryAsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobHook;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class AsyncJobRescheduleHookTest {
    @Test
    void notifiesContinuationOnlyAfterThePendingStateIsPersisted() {
        Instant now = Instant.parse("2026-11-07T00:00:00Z");
        var repository = new InMemoryAsyncJobRepository();
        repository.insert(AsyncJob.create(7L, 11L, 9001L, "continuation", "test", "1", Map.of(), 1, now));
        var notifications = new AtomicInteger();
        var hook = new AsyncJobHook() {
            @Override public void onRescheduled(AsyncJob job) {
                var stored = repository.findById(job.jobId()).orElseThrow();
                assertThat(stored.status()).isEqualTo(AsyncJobStatus.PENDING);
                assertThat(stored.nextRunAt()).isEqualTo(now.plusSeconds(2));
                assertThat(stored.versionNo()).isEqualTo(job.versionNo());
                assertThat(stored.sourceAppId()).isEqualTo(11L);
                notifications.incrementAndGet();
            }
        };
        var handler = new AsyncJobHandler() {
            @Override public String jobType() { return "continuation"; }
            @Override public AsyncJobResult handle(AsyncJob job) {
                return AsyncJobResult.rescheduleAtPreservingRetryBudget(now.plusSeconds(2), Map.of("reason", "CONTROL"));
            }
        };
        var worker = new AsyncJobWorker(repository, List.of(handler), Clock.fixed(now, ZoneOffset.UTC),
                Duration.ofSeconds(10), new AsyncHookDispatcher(List.of(hook)));

        assertThat(worker.runById(9001L)).isTrue();
        assertThat(repository.findById(9001L).orElseThrow().status()).isEqualTo(AsyncJobStatus.PENDING);
        assertThat(notifications).hasValue(1);
    }
}
