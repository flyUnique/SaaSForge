package io.saasforge.asynctask.adapter.transaction;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackException;
import io.saasforge.asynctask.core.AsyncJobWritebackFailure;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.asynctask.port.AsyncJobWritebackUseCase;
import io.saasforge.security.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.regex.Pattern;

public final class TransactionalAsyncJobResultWritebackService implements AsyncJobWritebackUseCase {

    private static final Logger log = LoggerFactory.getLogger(TransactionalAsyncJobResultWritebackService.class);

    private static final Pattern SAFE_STEP_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]*");

    private final AsyncJobResultWritebackProcessor processor;
    private final AsyncJobProgressService progressService;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;
    private final AsyncJobTrigger trigger;

    public TransactionalAsyncJobResultWritebackService(
            AsyncJobResultWritebackProcessor processor,
            AsyncJobProgressService progressService,
            Clock clock,
            TransactionTemplate transactionTemplate,
            AsyncJobTrigger trigger
    ) {
        this.processor = Objects.requireNonNull(processor, "processor must not be null");
        this.progressService = Objects.requireNonNull(progressService, "progressService must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.transactionTemplate = Objects.requireNonNull(transactionTemplate, "transactionTemplate must not be null");
        this.trigger = Objects.requireNonNull(trigger, "trigger must not be null");
    }

    @Override
    public AsyncJob updateProgress(AsyncJobWritebackContext context, int percent, String description) {
        validateProgress(percent);
        AsyncJob updated = execute(() -> {
            AsyncJob job = requireMutableJob(context, AsyncJobWritebackOperation.PROGRESS, clock.instant());
            return withJobTrace(job, () -> {
                if (percent < job.progressPercent()) {
                    return job;
                }
                return progressService.updateProgress(job, percent, description);
            });
        });
        log.info("asyncJobWritebackProgressAccepted tenantId={} jobId={} attempt={} requestedPercent={} jobStatus={} traceId={}",
                context.tenantId(), context.jobId(), context.attempt(), percent, updated.status(), updated.traceId());
        return updated;
    }

    @Override
    public AsyncJob updateStepResult(
            AsyncJobWritebackContext context,
            String stepName,
            AsyncJobStepStatus status,
            Map<String, Object> safePayload,
            String safeErrorMessage
    ) {
        AsyncJob updated = execute(() -> {
            AsyncJob job = requireMutableJob(context, AsyncJobWritebackOperation.STEP_RESULT, clock.instant());
            requireScopedStepName(stepName, context.attempt());
            return withJobTrace(
                    job,
                    () -> progressService.updateStepResult(job, stepName, status, safePayload, safeErrorMessage)
            );
        });
        log.info("asyncJobWritebackStepAccepted tenantId={} jobId={} attempt={} stepName={} stepStatus={} jobStatus={} traceId={}",
                context.tenantId(), context.jobId(), context.attempt(), stepName, status, updated.status(), updated.traceId());
        return updated;
    }

    @Override
    public AsyncJob writeAuthenticatedResult(String bearer, Long jobId, Map<String, Object> payload) {
        var authenticated = processor.authenticateResult(bearer, jobId, payload);
        return writeResult(authenticated.command(), authenticated);
    }

    @Override
    public AsyncJob writeResult(AsyncJobWritebackCommand command) {
        return writeResult(command, null);
    }

    private AsyncJob writeResult(AsyncJobWritebackCommand command, AsyncJobResultWritebackProcessor.Authenticated authenticated) {
        WritebackResult result = writeResultInTransaction(command, authenticated, null);
        if (result.verification() != null) {
            var verification = result.verification();
            AsyncJobResultWritebackProcessor.Verified verified;
            try {
                verified = verification.verify();
            } catch (RuntimeException verificationFailure) {
                if (TransactionSynchronizationManager.isActualTransactionActive()) throw verificationFailure;
                var committed = transactionTemplate.execute(status -> processor.findCommittedResult(authenticated, verification));
                return committed.orElseThrow(() -> verificationFailure);
            }
            result = writeResultInTransaction(command, authenticated, verified);
        }
        triggerContinuation(result);
        AsyncJob updated = result.job();
        log.info("asyncJobWritebackResultAccepted tenantId={} jobId={} attempt={} payloadFieldCount={} jobStatus={} traceId={}",
                command.context().tenantId(), command.context().jobId(), command.context().attempt(),
                command.rawResultPayload().size(), updated.status(), updated.traceId());
        return updated;
    }

    private WritebackResult writeResultInTransaction(AsyncJobWritebackCommand command,
            AsyncJobResultWritebackProcessor.Authenticated authenticated, AsyncJobResultWritebackProcessor.Verified verified) {
        return executeResult(() -> {
            if (verified != null) {
                var committed = processor.findCommittedResult(authenticated, verified);
                if (committed.isPresent()) return new WritebackResult(committed.orElseThrow(), false, new AtomicBoolean(), null);
            }
            AsyncJob job = processor.requireCurrentJob(
                    command.context(),
                    AsyncJobWritebackOperation.RESULT,
                    command.receivedAt()
            );
            AsyncJobStatus originalStatus = job.status();
            WritebackResult result = withJobTrace(job, () -> {
                var attempt = processor.writeResultAttempt(command, authenticated, verified);
                return new WritebackResult(
                        attempt.job(),
                        originalStatus == AsyncJobStatus.WAITING_CALLBACK && attempt.job().status() == AsyncJobStatus.PENDING,
                        new AtomicBoolean(),
                        attempt.verification()
                );
            });
            if (result.newlyContinued()) {
                AsyncJobTrigger.requireSupported(trigger, result.job().triggerMode());
            }
            registerCommitObservation(result);
            return result;
        });
    }

    private AsyncJob requireMutableJob(
            AsyncJobWritebackContext context,
            AsyncJobWritebackOperation operation,
            Instant now
    ) {
        AsyncJob job = processor.requireCurrentJob(context, operation, now);
        if (job.timeoutAt() != null && !job.timeoutAt().isAfter(now) || isTerminal(job.status())) {
            throw failure(AsyncJobWritebackFailure.GONE, "async job writeback is no longer available");
        }
        if (job.status() != AsyncJobStatus.RUNNING && job.status() != AsyncJobStatus.WAITING_CALLBACK) {
            throw failure(AsyncJobWritebackFailure.STATE_CONFLICT, "async job state does not accept writeback");
        }
        return job;
    }

    private static void requireScopedStepName(String stepName, int attempt) {
        if (stepName == null) {
            throw failure(AsyncJobWritebackFailure.FORBIDDEN, "writeback step name is not allowed");
        }
        String runtimePrefix = "runtime-" + attempt + "-";
        String cloudFunctionPrefix = "cloud-function-" + attempt + "-";
        String suffix;
        if (stepName.startsWith(runtimePrefix)) {
            suffix = stepName.substring(runtimePrefix.length());
        } else if (stepName.startsWith(cloudFunctionPrefix)) {
            suffix = stepName.substring(cloudFunctionPrefix.length());
        } else {
            throw failure(AsyncJobWritebackFailure.FORBIDDEN, "writeback step name is not allowed");
        }
        if (!SAFE_STEP_NAME.matcher(suffix).matches()) {
            throw failure(AsyncJobWritebackFailure.FORBIDDEN, "writeback step name is not allowed");
        }
    }

    private static void validateProgress(int percent) {
        if (percent < 0 || percent > 100) {
            throw new IllegalArgumentException("percent must be between 0 and 100");
        }
    }

    private static boolean isTerminal(AsyncJobStatus status) {
        return status == AsyncJobStatus.SUCCEEDED
                || status == AsyncJobStatus.FAILED
                || status == AsyncJobStatus.CANCELLED
                || status == AsyncJobStatus.TIMEOUT;
    }

    private AsyncJob execute(WritebackAction action) {
        return Objects.requireNonNull(
                transactionTemplate.execute(status -> action.execute()),
                "transaction returned no async job"
        );
    }

    private WritebackResult executeResult(WritebackResultAction action) {
        return Objects.requireNonNull(
                transactionTemplate.execute(status -> action.execute()),
                "transaction returned no async job result"
        );
    }

    private void registerCommitObservation(WritebackResult result) {
        if (!result.newlyContinued()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("async job continuation requires transaction synchronization");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                result.commitObserved().set(true);
            }
        });
    }

    private void triggerContinuation(WritebackResult result) {
        if (!result.newlyContinued()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive() || result.commitObserved().get()) {
            trigger.trigger(result.job());
        }
    }

    private static <T> T withJobTrace(AsyncJob job, Supplier<T> action) {
        String traceId = job.traceId();
        if (traceId == null || traceId.isBlank()) {
            return action.get();
        }
        return TraceContext.callWithTraceId(traceId, action);
    }

    private static AsyncJobWritebackException failure(AsyncJobWritebackFailure failure, String message) {
        return new AsyncJobWritebackException(failure, message);
    }

    @FunctionalInterface
    private interface WritebackAction {
        AsyncJob execute();
    }

    @FunctionalInterface
    private interface WritebackResultAction {
        WritebackResult execute();
    }

    private record WritebackResult(AsyncJob job, boolean newlyContinued, AtomicBoolean commitObserved,
            AsyncJobResultWritebackProcessor.Verification verification) {
    }
}
