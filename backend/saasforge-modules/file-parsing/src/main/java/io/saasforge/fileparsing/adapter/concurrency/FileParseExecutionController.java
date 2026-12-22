package io.saasforge.fileparsing.adapter.concurrency;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobExecutionLane;
import io.saasforge.fileparsing.adapter.asynctask.FileParseRemoteStageDispatchAsyncJobHandler;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.config.FileParsingProperties;

import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class FileParseExecutionController implements AsyncJobExecutionLane, AutoCloseable {

    private static final Duration SHUTDOWN_GRACE_PERIOD = Duration.ofSeconds(30);
    private static final Set<String> SUPPORTED_JOB_TYPES = Set.of(
            FileParseRequestSubmissionService.JOB_TYPE,
            FileParseRemoteStageDispatchAsyncJobHandler.JOB_TYPE,
            io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeAsyncJobHandler.JOB_TYPE
    );

    private final java.util.function.Predicate<AsyncJob> selection;
    private final boolean virtualThreadsEnabled;
    private final ExecutorService executor;
    private final FileParseScopedLimiter jobLimiter;
    private final Set<Long> admittedJobIds = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closed = new AtomicBoolean();

    public FileParseExecutionController(FileParsingProperties.Execution settings) {
        this(settings, job -> SUPPORTED_JOB_TYPES.contains(job.jobType()));
    }

    public FileParseExecutionController(FileParsingProperties.Execution settings, java.util.function.Predicate<AsyncJob> selection) {
        this.selection = Objects.requireNonNull(selection);
        Objects.requireNonNull(settings, "settings must not be null").validate();
        this.virtualThreadsEnabled = settings.isVirtualThreadsEnabled();
        this.executor = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name(settings.getThreadNamePrefix(), 0).factory()
        );
        this.jobLimiter = new FileParseScopedLimiter(
                settings.getMaxConcurrentJobs(),
                settings.getMaxConcurrentJobsPerTenant()
        );
    }

    @Override
    public boolean supports(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        return virtualThreadsEnabled && selection.test(job);
    }

    @Override
    public boolean tryExecute(AsyncJob job, Runnable command) {
        Objects.requireNonNull(command, "command must not be null");
        if (!supports(job) || closed.get() || !admittedJobIds.add(job.jobId())) {
            return false;
        }
        FileParseScopedLimiter.Permit permit = jobLimiter.tryAcquire(job.tenantId());
        if (permit == null) {
            admittedJobIds.remove(job.jobId());
            return false;
        }
        try {
            executor.execute(() -> {
                try (permit) {
                    command.run();
                } finally {
                    admittedJobIds.remove(job.jobId());
                }
            });
            return true;
        } catch (RejectedExecutionException failure) {
            permit.close();
            admittedJobIds.remove(job.jobId());
            return false;
        } catch (RuntimeException failure) {
            permit.close();
            admittedJobIds.remove(job.jobId());
            throw failure;
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            executor.shutdown();
            boolean interrupted = false;
            try {
                if (!executor.awaitTermination(SHUTDOWN_GRACE_PERIOD.toMillis(), TimeUnit.MILLISECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException exception) {
                interrupted = true;
                executor.shutdownNow();
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }
}
