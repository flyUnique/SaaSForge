package io.saasforge.asynctask.core;

import io.saasforge.asynctask.adapter.memory.InMemoryAsyncJobRepository;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobEntityConverter;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.TenantIds;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AsyncJobPlatformExecutionTest {
    private static final Instant NOW = Instant.parse("2026-09-20T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static io.saasforge.asynctask.port.AsyncJobTrigger executionTrigger() {
        return new io.saasforge.asynctask.adapter.trigger.CompositeAsyncJobTrigger(List.of(
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled(),
                new io.saasforge.asynctask.adapter.trigger.MqAsyncJobTrigger(job -> { })));
    }

    @Test
    void explicitPlatformSubmissionPersistsWithoutFabricatedAppOrSystemActor() {
        var repository = new InMemoryAsyncJobRepository();
        var service = new AsyncJobService(
                repository,
                () -> 101L,
                CLOCK,
                executionTrigger()
        );
        var command = platformCommand("platform-1", AsyncJobTriggerMode.SCHEDULED);
        var job = service.submitOrGet(command);
        assertThat(job.sourceAppId()).isNull();
        assertThat(job.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
        assertThat(job.requestedBy().actorId()).isNull();
        assertThat(service.submitOrGet(command).jobId()).isEqualTo(job.jobId());
        assertThat(repository.findPlatformById(job.jobId())).isPresent();
        assertThat(repository.findById(1L, 11L, job.jobId())).isEmpty();
        assertThat(repository.findById(1L, 22L, job.jobId())).isEmpty();
        assertThatThrownBy(() -> repository.findById(1L, null, job.jobId())).isInstanceOf(NullPointerException.class);
        var converter = new AsyncJobEntityConverter(new tools.jackson.databind.json.JsonMapper());
        var reloaded = converter.toDomain(converter.toEntity(job));
        assertThat(reloaded.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
        assertThat(reloaded.sourceAppId()).isNull();
        assertThat(reloaded.requestedBy().actorId()).isNull();
    }

    @Test
    void appSubmissionRemainsIsolatedFromOtherAppsAndPlatform() {
        var repository = new InMemoryAsyncJobRepository();
        var ids = new AtomicLong(200);
        var service = new AsyncJobService(
                repository,
                ids::incrementAndGet,
                CLOCK,
                executionTrigger()
        );
        var app = service.submitOrGet(appCommand(11L, "shared"));
        assertThat(app.executionScope()).isEqualTo(ExecutionScope.APP);
        assertThat(repository.findById(1L, 11L, app.jobId())).isPresent();
        assertThat(repository.findById(1L, 22L, app.jobId())).isEmpty();
        assertThat(repository.findPlatformById(app.jobId())).isEmpty();
        var secondApp = service.submitOrGet(appCommand(22L, "shared"));
        var platform = service.submitOrGet(platformCommand("shared", AsyncJobTriggerMode.MQ));
        assertThat(Set.of(app.jobId(), secondApp.jobId(), platform.jobId())).hasSize(3);
        assertThat(service.findByIdempotencyKey(ExecutionScope.APP, 1L, 11L, "shared")).get()
                .extracting(AsyncJob::jobId).isEqualTo(app.jobId());
        assertThat(service.findByIdempotencyKey(ExecutionScope.APP, 1L, 22L, "shared")).get()
                .extracting(AsyncJob::jobId).isEqualTo(secondApp.jobId());
        assertThat(service.findByIdempotencyKey(ExecutionScope.PLATFORM, 1L, null, "shared")).get()
                .extracting(AsyncJob::jobId).isEqualTo(platform.jobId());
        assertThatThrownBy(() -> service.findByIdempotencyKey(ExecutionScope.APP, 1L, null, "shared"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> service.findByIdempotencyKey(ExecutionScope.PLATFORM, 1L, 11L, "shared"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> appCommand(null, "missing-app")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> appCommand(0L, "invalid-app")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AsyncJob.create(1L, null, 999L, AsyncJobRequester.system(),
                "platform-maintenance", "technical", "1", Map.of(), 1, null,
                AsyncJobTriggerMode.SCHEDULED, 0, null, null, NOW)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void platformSupportsAllConfiguredTriggerModesWithoutInventingAnApp() {
        for (AsyncJobTriggerMode mode : AsyncJobTriggerMode.values()) {
            var command = platformCommand("platform-" + mode.name(), mode);
            assertThat(command.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
            assertThat(command.sourceAppId()).isNull();
        }
    }

    @Test
    void platformExecutionRequiresHandlerOptInAndResumesPersistedSteps() {
        var repository = new InMemoryAsyncJobRepository();
        var ids = new AtomicLong(300);
        var service = new AsyncJobService(
                repository,
                ids::incrementAndGet,
                CLOCK,
                executionTrigger()
        );
        var denied = service.submit(platformCommand("denied", AsyncJobTriggerMode.SCHEDULED));
        var calls = new AtomicInteger();
        var appOnly = new AsyncJobHandler() {
            public String jobType() { return "platform-maintenance"; }
            public AsyncJobResult handle(AsyncJob job) {
                calls.incrementAndGet();
                return AsyncJobResult.success(Map.of());
            }
        };
        var worker = new AsyncJobWorker(repository, List.of(appOnly), CLOCK, Duration.ofSeconds(1));
        assertThat(worker.runById(denied.jobId())).isTrue();
        assertThat(calls).hasValue(0);
        assertThat(repository.findPlatformById(denied.jobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.FAILED);
        var allowed = service.submit(platformCommand("allowed", AsyncJobTriggerMode.SCHEDULED));
        var executor = new ResumableStepExecutor(repository, new AsyncJobProgressService(repository, CLOCK));
        var platformHandler = new AsyncJobHandler() {
            public String jobType() { return "platform-maintenance"; }
            public boolean supportsExecutionScope(ExecutionScope scope) { return scope == ExecutionScope.PLATFORM; }
            public AsyncJobResult handle(AsyncJob job) {
                var steps = List.of(new ResumableAsyncStep("maintenance", current -> {
                    calls.incrementAndGet();
                    assertThat(current.executionScope()).isEqualTo(ExecutionScope.PLATFORM);
                    return AsyncStepResult.success(Map.of("processed", 7));
                }));
                executor.execute(job, steps);
                return executor.execute(job, steps);
            }
        };
        assertThat(new AsyncJobWorker(repository, List.of(platformHandler), CLOCK, Duration.ofSeconds(1))
                .runById(allowed.jobId())).isTrue();
        var completed = repository.findPlatformById(allowed.jobId()).orElseThrow();
        assertThat(completed.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(completed.resultPayload()).containsEntry("processed", 7);
        assertThat(completed.steps()).hasSize(1);
        assertThat(calls).hasValue(1);
    }

    @Test
    void appWritebackCannotTargetPlatformJob() {
        var repository = new InMemoryAsyncJobRepository();
        var job = new AsyncJobService(
                repository,
                () -> 401L,
                CLOCK,
                io.saasforge.asynctask.port.AsyncJobTrigger.scheduled()
        )
                .submit(platformCommand("writeback", AsyncJobTriggerMode.SCHEDULED));
        var context = new AsyncJobWritebackContext(1L, 11L, job.jobId(), 1, "invocation",
                Set.of(AsyncJobWritebackOperation.RESULT), NOW, NOW.plusSeconds(60), "key");
        var processor = new AsyncJobResultWritebackProcessor(repository, List.of(),
                new AsyncJobResultTransitionService(CLOCK, Duration.ofSeconds(1), AsyncHookDispatcher.noop()));
        assertThatThrownBy(() -> processor.requireCurrentJob(context, AsyncJobWritebackOperation.RESULT, NOW))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        exception -> assertThat(exception.failure()).isEqualTo(AsyncJobWritebackFailure.GONE));
    }

    private static SubmitAsyncJobCommand platformCommand(String key, AsyncJobTriggerMode mode) {
        return new SubmitAsyncJobCommand(TenantIds.DEFAULT_PLATFORM_TENANT_ID, null,
                "platform-maintenance", "technical", "1", Map.of("executionReference", "scheduled-trigger:1"),
                1, key, mode, 0, null, null, false, ExecutionScope.PLATFORM);
    }

    private static SubmitAsyncJobCommand appCommand(Long appId, String key) {
        return new SubmitAsyncJobCommand(1L, appId, "platform-maintenance", "technical", "1", Map.of(),
                1, key, AsyncJobTriggerMode.SCHEDULED, 0, null, null, false);
    }
}
