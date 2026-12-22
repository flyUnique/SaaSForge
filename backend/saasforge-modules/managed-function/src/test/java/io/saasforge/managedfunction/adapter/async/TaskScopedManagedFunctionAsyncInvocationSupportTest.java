package io.saasforge.managedfunction.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaskScopedManagedFunctionAsyncInvocationSupportTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-25T10:00:00Z"), ZoneOffset.UTC);
    private static final Instant CREATED_AT = Instant.parse("2026-08-25T09:59:00Z");

    @Test
    void createWritebackIssuesTaskScopedTokenFromCurrentJobAndInvocationEvidence() {
        AsyncJob job = runningJob(7L, 42L, 9001L, 2, "inv-stage-1");
        AsyncJobRepository repository = repositoryReturning(job);
        RecordingTokenService tokenService = new RecordingTokenService("wb-token-1");
        TaskScopedManagedFunctionAsyncInvocationSupport support = support(repository, tokenService);

        ManagedFunctionEnvelopeCodec.Writeback writeback = support.createWriteback(command(
                "9001",
                "7",
                "42",
                "inv-stage-1"
        ));

        assertThat(writeback.baseUrl()).isEqualTo("https://api.example.test/api/v1/async-jobs/9001");
        assertThat(writeback.token()).isEqualTo("wb-token-1");
        assertThat(tokenService.lastContext().allowedOperations()).doesNotContain(AsyncJobWritebackOperation.NATIVE_RESULT);
        assertThat(writeback.expiresAt()).isEqualTo(job.timeoutAt());
        assertThat(tokenService.lastContext()).isEqualTo(new AsyncJobWritebackContext(
                7L,
                42L,
                9001L,
                2,
                "inv-stage-1",
                EnumSet.of(AsyncJobWritebackOperation.PROGRESS, AsyncJobWritebackOperation.STEP_RESULT, AsyncJobWritebackOperation.RESULT),
                CLOCK.instant(),
                job.timeoutAt(),
                "wb-v2"
        ));
    }

    @Test
    void genericWritebackStillRejectsWaitingParentWithValidInvocationEvidence() {
        var job = job(7L, 42L, 9001L, 2, "inv-stage-1", AsyncJobStatus.WAITING_CALLBACK);
        var tokens = new RecordingTokenService("wb-token-1");
        var support = support(repositoryReturning(job), tokens);

        assertThatThrownBy(() -> support.createWriteback(command("9001", "7", "42", "inv-stage-1")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("requires a running async job");
        assertThat(tokens.lastContext()).isNull();
    }

    @Test
    void createWritebackRejectsCommandWithoutExplicitAppId() {
        TaskScopedManagedFunctionAsyncInvocationSupport support = support(
                repositoryReturning(runningJob(7L, 42L, 9001L, 1, "inv-stage-1")),
                new RecordingTokenService("wb-token-1")
        );

        assertThatThrownBy(() -> support.createWriteback(command(
                "9001",
                "7",
                null,
                "inv-stage-1"
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("appId");
    }

    @Test
    void createWritebackRejectsMissingInvocationEvidence() {
        TaskScopedManagedFunctionAsyncInvocationSupport support = support(
                repositoryReturning(runningJob(7L, 42L, 9001L, 1, "other-invocation")),
                new RecordingTokenService("wb-token-1")
        );

        assertThatThrownBy(() -> support.createWriteback(command(
                "9001",
                "7",
                "42",
                "inv-stage-1"
        ))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("invocation evidence");
    }

    @Test
    void createWritebackRejectsSourceAppMismatch() {
        TaskScopedManagedFunctionAsyncInvocationSupport support = support(
                repositoryReturning(runningJob(7L, 43L, 9001L, 1, "inv-stage-1")),
                new RecordingTokenService("wb-token-1")
        );

        assertThatThrownBy(() -> support.createWriteback(command(
                "9001",
                "7",
                "42",
                "inv-stage-1"
        ))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("source app");
    }

    @Test
    void createWritebackRejectsJobWithoutFutureTimeout() {
        AsyncJob job = AsyncJob.rehydrate(
                7L,
                42L,
                9001L,
                AsyncJobRequester.system(),
                "file-parsing.pipeline",
                "file_parse",
                "request-1",
                Map.of(),
                3,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                CLOCK.instant(),
                "trace-1",
                CREATED_AT,
                List.of(prepareStep(1, "inv-stage-1")),
                AsyncJobStatus.RUNNING,
                1,
                0,
                "",
                Map.of(),
                null,
                CREATED_AT,
                CREATED_AT,
                null,
                CREATED_AT,
                1
        );
        TaskScopedManagedFunctionAsyncInvocationSupport support = support(
                repositoryReturning(job),
                new RecordingTokenService("wb-token-1")
        );

        assertThatThrownBy(() -> support.createWriteback(command(
                "9001",
                "7",
                "42",
                "inv-stage-1"
        ))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("future job timeout");
    }

    @Test
    void executeLocalAsyncDelegatesToLocalSupport() throws Exception {
        LocalAsyncInvocationSupport localSupport = mock(LocalAsyncInvocationSupport.class);
        TaskScopedManagedFunctionAsyncInvocationSupport support = new TaskScopedManagedFunctionAsyncInvocationSupport(
                repositoryReturning(runningJob(7L, 42L, 9001L, 1, "inv-stage-1")),
                new RecordingTokenService("wb-token-1"),
                URI.create("https://api.example.test"),
                "wb-v2",
                CLOCK,
                localSupport
        );
        FunctionDefinition definition = new FunctionDefinition(
                "demo.echo",
                Set.of(InvocationMode.ASYNC),
                Set.of(ManagedFunctionTransport.LOCAL),
                java.time.Duration.ofSeconds(30),
                1024,
                1024,
                input -> true,
                output -> true
        );
        Callable<Map<String, Object>> task = () -> Map.of("message", "ok");
        ManagedFunctionInvokeCommand command = command("9001", "7", "42", "inv-stage-1");

        support.executeLocalAsync(command, definition, task);

        verify(localSupport).executeLocalAsync(same(command), same(definition), same(task));
    }

    private static TaskScopedManagedFunctionAsyncInvocationSupport support(
            AsyncJobRepository repository,
            RecordingTokenService tokenService
    ) {
        return new TaskScopedManagedFunctionAsyncInvocationSupport(
                repository,
                tokenService,
                URI.create("https://api.example.test"),
                "wb-v2",
                CLOCK,
                mock(LocalAsyncInvocationSupport.class)
        );
    }

    private static AsyncJobRepository repositoryReturning(AsyncJob job) {
        AsyncJobRepository repository = mock(AsyncJobRepository.class);
        when(repository.findByIdForUpdate(job.tenantId(), job.sourceAppId(), job.jobId())).thenReturn(Optional.of(job));
        return repository;
    }

    private static AsyncJob runningJob(
            Long tenantId,
            Long sourceAppId,
            Long jobId,
            int attempt,
            String invocationCode
    ) {
        return job(tenantId, sourceAppId, jobId, attempt, invocationCode, AsyncJobStatus.RUNNING);
    }

    private static AsyncJob job(Long tenantId, Long sourceAppId, Long jobId, int attempt, String invocationCode, AsyncJobStatus status) {
        return AsyncJob.rehydrate(
                tenantId,
                sourceAppId,
                jobId,
                AsyncJobRequester.system(),
                "file-parsing.pipeline",
                "file_parse",
                "request-1",
                Map.of(),
                3,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                CLOCK.instant().plusSeconds(600),
                "trace-1",
                CREATED_AT,
                List.of(prepareStep(attempt, invocationCode)),
                status,
                attempt,
                0,
                "",
                Map.of(),
                null,
                CREATED_AT,
                CREATED_AT,
                null,
                CREATED_AT,
                1
        );
    }

    private static AsyncJobStep prepareStep(int attempt, String invocationCode) {
        return AsyncJobStep.succeeded(
                "prepare-cloud-function-" + attempt + "-1",
                Map.of("invocationCode", invocationCode)
        );
    }

    private static ManagedFunctionInvokeCommand command(
            String jobId,
            String tenantId,
            String appId,
            String invocationCode
    ) {
        return new ManagedFunctionInvokeCommand(
                "file-parse.document-preprocess-v1",
                InvocationMode.ASYNC,
                Map.of("contractVersion", "file-parse-stage/v1"),
                invocationCode,
                jobId,
                tenantId,
                appId,
                "trace-1"
        );
    }

    private static final class RecordingTokenService implements AsyncJobWritebackTokenService {

        private final String token;
        private final AtomicReference<AsyncJobWritebackContext> lastContext = new AtomicReference<>();

        private RecordingTokenService(String token) {
            this.token = token;
        }

        @Override
        public String issue(AsyncJobWritebackContext context) {
            lastContext.set(context);
            return token;
        }

        @Override
        public boolean supports(String token) {
            return this.token.equals(token);
        }

        @Override
        public AsyncJobWritebackContext verify(String token, Instant now) {
            return lastContext.get();
        }

        private AsyncJobWritebackContext lastContext() {
            return lastContext.get();
        }
    }

}
