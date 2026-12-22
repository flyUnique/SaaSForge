package io.saasforge.asynctask.core;

import io.saasforge.asynctask.port.AsyncJobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ResumableStepExecutorTest {

    private static final Long TENANT_ID = 2L;
    private static final Long SOURCE_APP_ID = 2L;
    private static final Long JOB_ID = 9001L;
    private static final Instant CREATED_AT = Instant.parse("2026-07-15T00:00:00Z");

    private AsyncJobRepository repository;
    private AsyncJobProgressService progress;
    private ResumableStepExecutor executor;
    private Function<AsyncJob, AsyncStepResult> firstAction;
    private Function<AsyncJob, AsyncStepResult> secondAction;

    @BeforeEach
    void setUp() {
        repository = mock(AsyncJobRepository.class);
        progress = mock(AsyncJobProgressService.class);
        executor = new ResumableStepExecutor(repository, progress);
        firstAction = mock();
        secondAction = mock();
    }

    @Test
    void skipsSucceededStepsAndExecutesFromFirstIncompleteStep() {
        AsyncJob latest = job();
        persistedStep(latest, "load:config", AsyncJobStepStatus.SUCCEEDED, Map.of("versionId", "101"));
        when(repository.findById(TENANT_ID, SOURCE_APP_ID, JOB_ID)).thenReturn(Optional.of(latest));
        when(secondAction.apply(latest)).thenReturn(AsyncStepResult.success(Map.of("validRows", 20)));

        AsyncJobResult result = executor.execute(job(), List.of(
                step("load:config", firstAction),
                step("validate:rows", secondAction)
        ));

        verifyNoInteractions(firstAction);
        verify(secondAction).apply(latest);
        verify(repository, times(2)).findById(TENANT_ID, SOURCE_APP_ID, JOB_ID);
        assertThat(result.resultPayload())
                .containsEntry("versionId", "101")
                .containsEntry("validRows", 20);
    }

    @Test
    void persistsEachSuccessfulStepBeforeStartingTheNextStep() {
        AsyncJob latest = job();
        when(repository.findById(TENANT_ID, SOURCE_APP_ID, JOB_ID)).thenReturn(Optional.of(latest));
        when(firstAction.apply(latest)).thenReturn(AsyncStepResult.success(Map.of()));
        when(secondAction.apply(latest)).thenReturn(AsyncStepResult.success(Map.of()));

        executor.execute(job(), List.of(step("one", firstAction), step("two", secondAction)));

        InOrder order = inOrder(progress, secondAction);
        order.verify(progress).updateStepResult(
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID,
                "one",
                AsyncJobStepStatus.SUCCEEDED,
                Map.of(),
                null
        );
        order.verify(secondAction).apply(latest);
    }

    @Test
    void mergesPersistedResultsInDeclaredStepOrder() {
        AsyncJob latest = job();
        persistedStep(latest, "two", AsyncJobStepStatus.SUCCEEDED, Map.of("shared", "second"));
        persistedStep(latest, "one", AsyncJobStepStatus.SUCCEEDED, Map.of("shared", "first"));
        when(repository.findById(TENANT_ID, SOURCE_APP_ID, JOB_ID)).thenReturn(Optional.of(latest));

        AsyncJobResult result = executor.execute(job(), List.of(
                step("one", firstAction),
                step("two", secondAction)
        ));

        assertThat(result.resultPayload()).containsEntry("shared", "second");
        verifyNoInteractions(firstAction, secondAction, progress);
    }

    @Test
    void rerunsPersistedFailedStep() {
        AsyncJob latest = job();
        persistedStep(latest, "one", AsyncJobStepStatus.FAILED, Map.of());
        when(repository.findById(TENANT_ID, SOURCE_APP_ID, JOB_ID)).thenReturn(Optional.of(latest));
        when(firstAction.apply(latest)).thenReturn(AsyncStepResult.success(Map.of("recovered", true)));

        AsyncJobResult result = executor.execute(job(), List.of(step("one", firstAction)));

        verify(firstAction).apply(latest);
        assertThat(result.resultPayload()).containsEntry("recovered", true);
    }

    @Test
    void persistsFailedResultBeforeReturningItsFailureSemantics() {
        AsyncJob latest = job();
        when(repository.findById(TENANT_ID, SOURCE_APP_ID, JOB_ID)).thenReturn(Optional.of(latest));
        when(firstAction.apply(latest)).thenReturn(AsyncStepResult.permanentFailure("invalid input"));

        AsyncJobResult result = executor.execute(job(), List.of(step("validate", firstAction)));

        verify(progress).updateStepResult(
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID,
                "validate",
                AsyncJobStepStatus.FAILED,
                Map.of(),
                "invalid input"
        );
        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("invalid input");
    }

    @Test
    void persistsThrownExceptionAsRetryableFailure() {
        AsyncJob latest = job();
        when(repository.findById(TENANT_ID, SOURCE_APP_ID, JOB_ID)).thenReturn(Optional.of(latest));
        when(firstAction.apply(latest)).thenThrow(new IllegalStateException("remote unavailable"));

        AsyncJobResult result = executor.execute(job(), List.of(step("invoke", firstAction)));

        verify(progress).updateStepResult(
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID,
                "invoke",
                AsyncJobStepStatus.FAILED,
                Map.of(),
                "remote unavailable"
        );
        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isTrue();
        assertThat(result.errorMessage()).isEqualTo("remote unavailable");
    }

    @Test
    void validatesStepDefinition() {
        assertThatThrownBy(() -> new ResumableAsyncStep(" ", firstAction))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("stepName must not be blank");
        assertThatThrownBy(() -> new ResumableAsyncStep("load", null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("action must not be null");
    }

    private static AsyncJob job() {
        return AsyncJob.create(
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID,
                "data_exchange_import",
                "data_exchange_template_version",
                "101",
                Map.of(),
                3,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                null,
                null,
                CREATED_AT
        );
    }

    private static void persistedStep(
            AsyncJob job,
            String stepName,
            AsyncJobStepStatus status,
            Map<String, Object> resultPayload
    ) {
        job.updateStepResult(stepName, status, resultPayload, null, CREATED_AT);
    }

    private static ResumableAsyncStep step(
            String stepName,
            Function<AsyncJob, AsyncStepResult> action
    ) {
        return new ResumableAsyncStep(stepName, action);
    }
}
