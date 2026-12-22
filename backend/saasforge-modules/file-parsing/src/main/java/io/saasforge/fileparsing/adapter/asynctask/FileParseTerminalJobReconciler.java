package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.application.operation.FileParseLifecycleService;
import io.saasforge.fileparsing.application.pipeline.FileParsePipelineJobPayload;
import io.saasforge.fileparsing.port.FileParseTerminalJobRecoveryPort;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/** Repairs only local terminal state and required Outbox intents; never executes parsing. */
public final class FileParseTerminalJobReconciler implements AsyncJobReconciliationContributor {
    private static final Logger LOGGER = Logger.getLogger(FileParseTerminalJobReconciler.class.getName());
    private final FileParseTerminalJobRecoveryPort pending;
    private final AsyncJobRepository jobs;
    private final FileParseLifecycleService lifecycle;
    private final AtomicLong cursor = new AtomicLong();

    public FileParseTerminalJobReconciler(FileParseTerminalJobRecoveryPort pending, AsyncJobRepository jobs,
            FileParseLifecycleService lifecycle) {
        this.pending = Objects.requireNonNull(pending);
        this.jobs = Objects.requireNonNull(jobs);
        this.lifecycle = Objects.requireNonNull(lifecycle);
    }
    @Override
    public void reconcile(int limit) {
        if (limit < 1) { return; }
        var batch = pending.findPending(cursor.get(), Math.min(500, limit));
        if (batch.isEmpty() && cursor.getAndSet(0) != 0) {
            batch = pending.findPending(0L, Math.min(500, limit));
        }
        for (var reference : batch) {
            cursor.set(reference.requestId());
            try {
                var job = jobs.findById(reference.tenantId(), reference.sourceAppId(), reference.jobId()).orElse(null);
                if (job == null || (job.status() != AsyncJobStatus.FAILED && job.status() != AsyncJobStatus.TIMEOUT)) { continue; }
                if (!FileParsePipelineJobPayload.from(job).requestId().equals(reference.requestId())) { continue; }
                lifecycle.reconcileFailedJob(job, reference.requestVersion());
            } catch (RuntimeException failure) {
                LOGGER.warning("file parse terminal recovery deferred: " + failure.getClass().getSimpleName());
            }
        }
    }
}
