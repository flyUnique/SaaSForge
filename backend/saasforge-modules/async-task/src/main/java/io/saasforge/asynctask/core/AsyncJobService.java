package io.saasforge.asynctask.core;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import io.saasforge.security.TraceContext;
import io.saasforge.security.ExecutionScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

@org.springframework.transaction.annotation.Transactional
public class AsyncJobService {

    private static final Logger log = LoggerFactory.getLogger(AsyncJobService.class);

    private final AsyncJobRepository repository;
    private final Supplier<Long> jobIdSupplier;
    private final Clock clock;
    private final AsyncJobTrigger trigger;
    private final AsyncJobMetrics metrics;

    public AsyncJobService(
            AsyncJobRepository repository,
            Supplier<Long> jobIdSupplier,
            Clock clock,
            AsyncJobTrigger trigger
    ) {
        this(repository, jobIdSupplier, clock, trigger, AsyncJobMetrics.noop());
    }

    public AsyncJobService(
            AsyncJobRepository repository,
            Supplier<Long> jobIdSupplier,
            Clock clock,
            AsyncJobTrigger trigger,
            AsyncJobMetrics metrics
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.jobIdSupplier = Objects.requireNonNull(jobIdSupplier, "jobIdSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.trigger = Objects.requireNonNull(trigger, "trigger must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
    }

    public AsyncJob submit(SubmitAsyncJobCommand command) {
        return submit(command, AsyncJobRequester.system());
    }

    public AsyncJob submit(SubmitAsyncJobCommand command, AsyncJobRequester requester) {
        return submit(command,requester,null);
    }

    public AsyncJob submit(SubmitAsyncJobCommand command, AsyncJobRequester requester, io.saasforge.security.SecurityContext authorization) {
        requireAdmissionContext(command,requester,authorization);
        Objects.requireNonNull(requester, "requester must not be null");
        AsyncJobTrigger.requireSupported(trigger, Objects.requireNonNull(command, "command must not be null").triggerMode());
        lockSubmission(command);
        AsyncJob job = AsyncJob.create(
                Objects.requireNonNull(command, "command must not be null"),
                jobIdSupplier.get(),
                Objects.requireNonNull(requester, "requester must not be null"),
                authorization==null?TraceContext.currentTraceId():authorization.traceId(),
                clock.instant()
        );
        repository.insert(job);
        trigger.prepare(new AsyncJobAdmission(job,authorization));
        metrics.recordSubmitted(job.jobType(), job.bizType());
        trigger.trigger(job);
        log.info(
                "asyncJobSubmitted tenantId={} sourceAppId={} jobId={} jobType={} bizType={} bizId={} triggerMode={} status={} traceId={}",
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                job.jobType(),
                job.bizType(),
                job.bizId(),
                job.triggerMode(),
                job.status(),
                job.traceId()
        );
        return job;
    }

    public AsyncJob submitOrGet(SubmitAsyncJobCommand command) {
        return submitOrGet(command, AsyncJobRequester.system());
    }

    public AsyncJob submitOrGet(SubmitAsyncJobCommand command, AsyncJobRequester requester) {
        return submitOrGetInternal(command,requester,null,null);
    }

    /** Creates/reuses a child with its owner's exact deadline, without a two-clock-read duration drift. */
    public AsyncJob submitOrGetWithDeadline(SubmitAsyncJobCommand command, AsyncJobRequester requester, java.time.Instant deadline) {
        Objects.requireNonNull(deadline,"absolute deadline must not be null");
        if (Objects.requireNonNull(command).timeout()!=null) throw new IllegalArgumentException("absolute deadline submission cannot also specify a relative timeout");
        return submitOrGetInternal(command,requester,io.saasforge.common.persistence.DatabaseTimestampPrecision.microseconds(deadline),null);
    }

    /** Refuses an exhausted owning deadline without rolling back the caller's known no-effect result. */
    public Optional<AsyncJob> trySubmitOrGetWithDeadline(SubmitAsyncJobCommand command, AsyncJobRequester requester,
            java.time.Instant deadline) {
        Objects.requireNonNull(deadline, "absolute deadline must not be null");
        if (Objects.requireNonNull(command).timeout() != null) {
            throw new IllegalArgumentException("absolute deadline submission cannot also specify a relative timeout");
        }
        return Optional.ofNullable(submitOrGetInternal(command, requester,
                io.saasforge.common.persistence.DatabaseTimestampPrecision.microseconds(deadline), null, true));
    }

    public AsyncJob submitOrGet(SubmitAsyncJobCommand command,AsyncJobRequester requester,io.saasforge.security.SecurityContext authorization) {
        return submitOrGetInternal(command,requester,null,authorization);
    }

    private AsyncJob submitOrGetInternal(SubmitAsyncJobCommand command, AsyncJobRequester requester, java.time.Instant deadline,io.saasforge.security.SecurityContext authorization) {
        return submitOrGetInternal(command, requester, deadline, authorization, false);
    }

    private AsyncJob submitOrGetInternal(SubmitAsyncJobCommand command, AsyncJobRequester requester, java.time.Instant deadline,
            io.saasforge.security.SecurityContext authorization, boolean refuseExpired) {
        requireAdmissionContext(command,requester,authorization);
        SubmitAsyncJobCommand requiredCommand = Objects.requireNonNull(command, "command must not be null");
        AsyncJobRequester requiredRequester = Objects.requireNonNull(requester, "requester must not be null");
        String idempotencyKey = requireIdempotencyKey(requiredCommand.idempotencyKey());
        AsyncJobTrigger.requireSupported(trigger, requiredCommand.triggerMode());
        repository.lockSubmission(requiredCommand.executionScope(),requiredCommand.tenantId(),requiredCommand.sourceAppId(),idempotencyKey);
        Optional<AsyncJob> existing = repository.findByIdempotencyKey(
                requiredCommand.executionScope(),
                requiredCommand.tenantId(),
                requiredCommand.sourceAppId(),
                idempotencyKey
        );
        if (existing.isPresent()) {
            return requireMatchingDeadline(requireMatchingBusinessReference(existing.orElseThrow(), requiredCommand),deadline);
        }

        java.time.Instant now=clock.instant();
        SubmitAsyncJobCommand effective=requiredCommand;
        if (deadline!=null) {
            if (!deadline.isAfter(now)) {
                if (refuseExpired) return null;
                throw new IllegalArgumentException("absolute async job deadline has expired");
            }
            effective=new SubmitAsyncJobCommand(requiredCommand.tenantId(),requiredCommand.sourceAppId(),requiredCommand.jobType(),requiredCommand.bizType(),requiredCommand.bizId(),
                    requiredCommand.payload(),requiredCommand.maxAttempts(),requiredCommand.idempotencyKey(),requiredCommand.triggerMode(),requiredCommand.priority(),
                    java.time.Duration.between(now,deadline),requiredCommand.nextRunAt(),requiredCommand.retryOnTimeout(),requiredCommand.executionScope(),requiredCommand.triggerReference());
        }
        AsyncJob job = AsyncJob.create(
                effective,
                jobIdSupplier.get(),
                requiredRequester,
                authorization==null?TraceContext.currentTraceId():authorization.traceId(),
                now
        );
        try {
            repository.insert(job);
        } catch (DuplicateKeyException duplicateKeyException) {
            return repository.findByIdempotencyKey(requiredCommand.executionScope(), requiredCommand.tenantId(), requiredCommand.sourceAppId(), idempotencyKey)
                    .map(winner -> requireMatchingDeadline(requireMatchingBusinessReference(winner, requiredCommand),deadline))
                    .orElseThrow(() -> duplicateKeyException);
        }
        trigger.prepare(new AsyncJobAdmission(job,authorization));
        metrics.recordSubmitted(job.jobType(), job.bizType());
        trigger.trigger(job);
        log.info(
                "asyncJobSubmitted tenantId={} sourceAppId={} jobId={} jobType={} bizType={} bizId={} triggerMode={} status={} traceId={}",
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                job.jobType(),
                job.bizType(),
                job.bizId(),
                job.triggerMode(),
                job.status(),
                job.traceId()
        );
        return job;
    }

    private static AsyncJob requireMatchingDeadline(AsyncJob job,java.time.Instant deadline) {
        if (deadline!=null && !deadline.equals(job.timeoutAt())) throw new IllegalArgumentException("idempotencyKey is already bound to another async job deadline");
        return job;
    }

    public AsyncJob submitWaitingInput(
            SubmitAsyncJobCommand command,
            AsyncJobRequester requester,
            String description
    ) {
        Objects.requireNonNull(requester, "requester must not be null");
        requireText(description);
        AsyncJobTrigger.requireSupported(trigger, Objects.requireNonNull(command, "command must not be null").triggerMode());
        lockSubmission(command);
        AsyncJob job = AsyncJob.createWaitingInput(
                Objects.requireNonNull(command, "command must not be null"),
                jobIdSupplier.get(),
                Objects.requireNonNull(requester, "requester must not be null"),
                requireText(description),
                TraceContext.currentTraceId(),
                clock.instant()
        );
        repository.insert(job);
        trigger.prepare(new AsyncJobAdmission(job,null));
        metrics.recordSubmitted(job.jobType(), job.bizType());
        log.info(
                "asyncJobSubmitted tenantId={} sourceAppId={} jobId={} jobType={} bizType={} bizId={} triggerMode={} status={} traceId={}",
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                job.jobType(),
                job.bizType(),
                job.bizId(),
                job.triggerMode(),
                job.status(),
                job.traceId()
        );
        return job;
    }

    public Optional<AsyncJob> findByIdempotencyKey(ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
        Objects.requireNonNull(executionScope, "executionScope must not be null").validate(tenantId, sourceAppId);
        return repository.findByIdempotencyKey(executionScope, tenantId, sourceAppId, requireIdempotencyKey(idempotencyKey));
    }

    private void lockSubmission(SubmitAsyncJobCommand command) {
        if (command.idempotencyKey()!=null) repository.lockSubmission(command.executionScope(),command.tenantId(),command.sourceAppId(),requireIdempotencyKey(command.idempotencyKey()));
    }

    private static void requireAdmissionContext(SubmitAsyncJobCommand command,AsyncJobRequester requester,io.saasforge.security.SecurityContext authorization) {
        Objects.requireNonNull(command);Objects.requireNonNull(requester);
        if (authorization==null) return;
        if (!requester.equals(AsyncJobRequester.fromSecurityContext(authorization)) || !command.tenantId().equals(authorization.tenantId())
                || (command.executionScope()==ExecutionScope.APP && !command.sourceAppId().equals(authorization.appId()))
                || (command.executionScope()==ExecutionScope.PLATFORM && !"ADMIN".equals(authorization.tenantContext().tenantType()))) {
            throw new IllegalArgumentException("task admission context does not match its scope and requester");
        }
    }

    private static String requireText(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("description must not be blank");
        }
        return value;
    }

    private static String requireIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey must not be blank");
        }
        return idempotencyKey;
    }

    private static AsyncJob requireMatchingBusinessReference(
            AsyncJob job,
            SubmitAsyncJobCommand command
    ) {
        if (job.executionScope() != command.executionScope()
                || !Objects.equals(job.sourceAppId(), command.sourceAppId())
                || !job.jobType().equals(command.jobType())
                || !job.bizType().equals(command.bizType())
                || !job.bizId().equals(command.bizId())
                || job.triggerMode()!=command.triggerMode()
                || !Objects.equals(job.triggerReference(),command.triggerReference())) {
            throw new IllegalArgumentException("idempotencyKey is already used by another async job");
        }
        return job;
    }
}
