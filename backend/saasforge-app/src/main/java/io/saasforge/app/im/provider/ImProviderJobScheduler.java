package io.saasforge.app.im.provider;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.im.core.ImScope;
import io.saasforge.security.ExecutionScope;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.transaction.support.TransactionOperations;

final class ImProviderJobScheduler {
    enum Kind {
        IM_PROVIDER_ATTACHMENT(Duration.ofMinutes(4)),
        IM_DINGTALK_CARD(Duration.ofSeconds(45));

        private final Duration timeout;

        Kind(Duration timeout) {
            this.timeout = timeout;
        }
    }

    private final AsyncJobService jobs;
    private final AsyncJobRepository rows;
    private final Clock clock;
    private final TransactionOperations transactions;

    ImProviderJobScheduler(AsyncJobService jobs, AsyncJobRepository rows, Clock clock, TransactionOperations transactions) {
        this.jobs = jobs;
        this.rows = rows;
        this.clock = clock;
        this.transactions = transactions;
    }

    /** Returns false when the exact business work was cancelled. */
    boolean ensure(Kind kind, ImScope scope, Long id, Instant nextRunAt) {
        return Boolean.TRUE.equals(transactions.execute(tx -> ensureInTransaction(kind, scope, id, nextRunAt)));
    }

    private boolean ensureInTransaction(Kind kind, ImScope scope, Long id, Instant nextRunAt) {
        var previous = latest(kind, scope, id).orElse(null);
        if (previous != null && !replaceable(kind, previous.status())) {
            return previous.status() != AsyncJobStatus.CANCELLED;
        }
        String key = kind.name() + ":" + scope.sourceAppId() + ":" + id + ":" + (previous == null ? 0 : previous.jobId());
        jobs.submitOrGet(new SubmitAsyncJobCommand(scope.tenantId(), scope.sourceAppId(), kind.name(), kind.name(),
                id.toString(), Map.of("workId", id.toString()), 5, key, AsyncJobTriggerMode.THREAD, 0,
                kind.timeout, nextRunAt, true), AsyncJobRequester.system());
        return true;
    }

    private static boolean replaceable(Kind kind, AsyncJobStatus status) {
        return status == AsyncJobStatus.FAILED || status == AsyncJobStatus.TIMEOUT
                || kind == Kind.IM_DINGTALK_CARD && status == AsyncJobStatus.SUCCEEDED;
    }

    boolean cancellationRequested(Kind kind, ImScope scope, Long id) {
        return latest(kind, scope, id).filter(job -> job.status() == AsyncJobStatus.CANCELLED
                || job.cancellationRequestedAt() != null).isPresent();
    }

    private Optional<AsyncJob> latest(Kind kind, ImScope scope, Long id) {
        return rows.findLatestByBusinessReference(scope.tenantId(), scope.sourceAppId(), kind.name(), kind.name(), id.toString());
    }

    static Long reference(Kind kind, AsyncJob job) {
        if (job.executionScope() != ExecutionScope.APP || !kind.name().equals(job.jobType())
                || !kind.name().equals(job.bizType()) || !job.payload().keySet().equals(Set.of("workId"))) {
            throw new IllegalArgumentException("IM provider job scope mismatch");
        }
        Long id = LongValueContract.positiveString(job.payload().get("workId"), "workId");
        if (!id.toString().equals(job.bizId())) {
            throw new IllegalArgumentException("IM provider job reference mismatch");
        }
        return id;
    }

    boolean current(AsyncJob job) {
        return rows.findLatestByBusinessReference(job.tenantId(), job.sourceAppId(), job.jobType(), job.bizType(), job.bizId())
                .filter(current -> current.jobId().equals(job.jobId()) && current.status() == AsyncJobStatus.RUNNING
                        && current.versionNo() == job.versionNo() && current.cancellationRequestedAt() == null
                        && current.timeoutAt() != null && current.timeoutAt().isAfter(clock.instant()))
                .isPresent();
    }
}
