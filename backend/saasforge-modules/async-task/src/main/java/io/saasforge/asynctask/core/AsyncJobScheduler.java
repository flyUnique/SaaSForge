package io.saasforge.asynctask.core;

import io.saasforge.asynctask.port.AsyncJobExecutionDispatcher;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class AsyncJobScheduler {

    private static final Logger LOG = LoggerFactory.getLogger(AsyncJobScheduler.class);
    private static final int RUNNABLE_SCAN_PAGE_SIZE = 64;
    private static final int RUNNABLE_HEAD_RECHECK_SIZE = 64;
    private static final int RUNNABLE_REWIND_PAGE_SIZE = 64;
    private static final int MAX_RUNNABLE_CANDIDATES_PER_RUN = 256;
    private final AsyncJobWorker worker;
    private final List<AsyncJobReconciliationContributor> contributors;
    private final AsyncJobExecutionDispatcher executionDispatcher;
    private final AsyncJobTrigger trigger;
    private AsyncJobRunnableCursor runnableScanCursor;
    private AsyncJobRunnableCursor runnableRewindCursor;
    private AsyncJobRunnableCursor runnableRewindBoundary;
    private boolean mqRecheckTurn = true;
    private boolean mqHeadTurn = true;

    public AsyncJobScheduler(AsyncJobWorker worker) {
        this(worker, List.of(), null);
    }

    public AsyncJobScheduler(AsyncJobWorker worker, List<AsyncJobReconciliationContributor> contributors) {
        this(worker, contributors, null);
    }

    public AsyncJobScheduler(
            AsyncJobWorker worker,
            List<AsyncJobReconciliationContributor> contributors,
            AsyncJobExecutionDispatcher executionDispatcher
    ) {
        this(worker, contributors, executionDispatcher, null);
    }

    public AsyncJobScheduler(AsyncJobWorker worker, List<AsyncJobReconciliationContributor> contributors,
            AsyncJobExecutionDispatcher executionDispatcher, AsyncJobTrigger trigger) {
        this.worker = Objects.requireNonNull(worker, "worker must not be null");
        this.contributors = List.copyOf(contributors);
        this.executionDispatcher = executionDispatcher;
        this.trigger = trigger;
    }

    public int runDueJobs(int maxJobs) {
        return runDueJobsWithSummary(maxJobs).processedJobs();
    }

    public synchronized AsyncJobSchedulerRunSummary runDueJobsWithSummary(int maxJobs) {
        int limit = Math.max(maxJobs, 0);
        if (limit > 0) {
            for (var contributor : contributors) {
                try { contributor.reconcile(Math.min(limit, 100)); }
                catch (RuntimeException failure) {
                    LOG.warn("asyncReconciliationFailed contributor={} errorType={}",
                            contributor.getClass().getName(), failure.getClass().getSimpleName());
                }
            }
        }
        int timedOutWaitingInputJobs = worker.expireTimedOutWaitingInputJobs(limit);
        int remaining = limit - timedOutWaitingInputJobs;
        int timedOutWaitingCallbackJobs = 0;
        if (remaining > 0) {
            timedOutWaitingCallbackJobs = worker.expireTimedOutWaitingCallbackJobs(remaining);
            remaining -= timedOutWaitingCallbackJobs;
        }
        int timedOutRunningJobs = 0;
        if (remaining > 0) {
            timedOutRunningJobs = worker.expireRunningJobs(remaining);
            remaining -= timedOutRunningJobs;
        }
        int timedOutQueuedJobs = 0;
        if (remaining > 0) {
            timedOutQueuedJobs = worker.expireQueuedJobs(remaining);
            remaining -= timedOutQueuedJobs;
        }
        int executedRunnableJobs = 0;
        int dispatchedRunnableJobs = 0;
        if (remaining > 0) {
            // MQ publication does not claim/remove the runnable job. Reserve forward
            // progress when rechecking the same head, including one-job scheduler budgets.
            int mqRecheckBudget = remaining > 1 ? remaining - 1 : (mqRecheckTurn ? 1 : 0);
            mqRecheckTurn = !mqRecheckTurn;
            int mqHeadBudget = mqRecheckBudget / 2 + (mqRecheckBudget % 2 == 1 && mqHeadTurn ? 1 : 0);
            int mqRewindBudget = mqRecheckBudget - mqHeadBudget;
            if (mqRecheckBudget > 0) { mqHeadTurn = !mqHeadTurn; }
            int scannedCandidates = 0;
            Set<Long> seenJobIds = new HashSet<>();
            AsyncJobRunnableCursor cursor = runnableScanCursor;
            List<AsyncJob> headCandidates = worker.findRunnableAfter(
                    null,
                    Math.min(RUNNABLE_HEAD_RECHECK_SIZE, MAX_RUNNABLE_CANDIDATES_PER_RUN)
            );
            for (AsyncJob job : headCandidates) {
                scannedCandidates += 1;
                if (job.triggerMode() == AsyncJobTriggerMode.MQ && mqHeadBudget == 0) {
                    continue;
                }
                seenJobIds.add(job.jobId());
                RunnableJobExecution execution = executeCandidate(job);
                if (execution == RunnableJobExecution.DISPATCHED) {
                    if (job.triggerMode() == AsyncJobTriggerMode.MQ) { mqHeadBudget -= 1; }
                    dispatchedRunnableJobs += 1;
                    remaining -= 1;
                } else if (execution == RunnableJobExecution.EXECUTED) {
                    executedRunnableJobs += 1;
                    remaining -= 1;
                }
                if (remaining == 0 || scannedCandidates == MAX_RUNNABLE_CANDIDATES_PER_RUN) {
                    break;
                }
            }
            if (cursor == null && !headCandidates.isEmpty()
                    && headCandidates.stream().noneMatch(job -> job.triggerMode() == AsyncJobTriggerMode.MQ)) {
                cursor = AsyncJobRunnableCursor.from(headCandidates.getLast());
            }
            if (runnableScanCursor != null
                    && remaining > 0
                    && scannedCandidates < MAX_RUNNABLE_CANDIDATES_PER_RUN) {
                if (runnableRewindBoundary == null) {
                    runnableRewindBoundary = runnableScanCursor;
                    runnableRewindCursor = headCandidates.isEmpty()
                            || headCandidates.stream().anyMatch(job -> job.triggerMode() == AsyncJobTriggerMode.MQ)
                            ? null
                            : AsyncJobRunnableCursor.from(headCandidates.getLast());
                }
                int rewindPageSize = Math.min(
                        RUNNABLE_REWIND_PAGE_SIZE,
                        MAX_RUNNABLE_CANDIDATES_PER_RUN - scannedCandidates
                );
                List<AsyncJob> rewindCandidates = worker.findRunnableAfter(runnableRewindCursor, rewindPageSize);
                boolean rewindComplete = rewindCandidates.isEmpty();
                for (AsyncJob job : rewindCandidates) {
                    AsyncJobRunnableCursor candidateCursor = AsyncJobRunnableCursor.from(job);
                    if (runnableRewindBoundary.precedes(job)) {
                        rewindComplete = true;
                        break;
                    }
                    // Keep the next unseen MQ admission for the next quota-bearing pass.
                    // Skipping it would permanently miss interior candidates in persistent pages.
                    if (job.triggerMode() == AsyncJobTriggerMode.MQ && mqRewindBudget == 0
                            && !seenJobIds.contains(job.jobId())) {
                        break;
                    }
                    runnableRewindCursor = candidateCursor;
                    scannedCandidates += 1;
                    if ((job.triggerMode() != AsyncJobTriggerMode.MQ || mqRewindBudget > 0)
                            && seenJobIds.add(job.jobId())) {
                        RunnableJobExecution execution = executeCandidate(job);
                        if (execution == RunnableJobExecution.DISPATCHED) {
                            if (job.triggerMode() == AsyncJobTriggerMode.MQ) { mqRewindBudget -= 1; }
                            dispatchedRunnableJobs += 1;
                            remaining -= 1;
                        } else if (execution == RunnableJobExecution.EXECUTED) {
                            executedRunnableJobs += 1;
                            remaining -= 1;
                        }
                    }
                    if (candidateCursor.equals(runnableRewindBoundary)) {
                        rewindComplete = true;
                    }
                    if (rewindComplete
                            || remaining == 0
                            || scannedCandidates == MAX_RUNNABLE_CANDIDATES_PER_RUN) {
                        break;
                    }
                }
                if (rewindComplete) {
                    clearRunnableRewind();
                }
            }
            while (remaining > 0 && scannedCandidates < MAX_RUNNABLE_CANDIDATES_PER_RUN) {
                int pageSize = Math.min(
                        RUNNABLE_SCAN_PAGE_SIZE,
                        MAX_RUNNABLE_CANDIDATES_PER_RUN - scannedCandidates
                );
                List<AsyncJob> candidates = worker.findRunnableAfter(cursor, pageSize);
                if (candidates.isEmpty()) {
                    cursor = null;
                    clearRunnableRewind();
                    break;
                }
                for (AsyncJob job : candidates) {
                    cursor = AsyncJobRunnableCursor.from(job);
                    scannedCandidates += 1;
                    if (!seenJobIds.add(job.jobId())) {
                        continue;
                    }
                    RunnableJobExecution execution = executeCandidate(job);
                    if (execution == RunnableJobExecution.DISPATCHED) {
                        dispatchedRunnableJobs += 1;
                        remaining -= 1;
                    } else if (execution == RunnableJobExecution.EXECUTED) {
                        executedRunnableJobs += 1;
                        remaining -= 1;
                    }
                    if (remaining == 0 || scannedCandidates == MAX_RUNNABLE_CANDIDATES_PER_RUN) {
                        break;
                    }
                }
            }
            runnableScanCursor = cursor;
        }
        return new AsyncJobSchedulerRunSummary(
                limit,
                timedOutWaitingInputJobs,
                timedOutWaitingCallbackJobs,
                timedOutRunningJobs,
                timedOutQueuedJobs,
                dispatchedRunnableJobs,
                executedRunnableJobs
        );
    }

    private void clearRunnableRewind() {
        runnableRewindCursor = null;
        runnableRewindBoundary = null;
    }

    private RunnableJobExecution executeCandidate(AsyncJob job) {
        if (job.triggerMode() == AsyncJobTriggerMode.MQ) {
            if (trigger == null || !trigger.supports(AsyncJobTriggerMode.MQ)) {
                LOG.warn("asyncMqRecoveryUnavailable jobId={}", job.jobId());
                return RunnableJobExecution.SKIPPED;
            }
            try {
                trigger.trigger(job);
                return RunnableJobExecution.DISPATCHED;
            } catch (RuntimeException failure) {
                LOG.warn("asyncMqRecoveryPublicationFailed jobId={} errorType={}",
                        job.jobId(), failure.getClass().getSimpleName());
                return RunnableJobExecution.SKIPPED;
            }
        }
        if (executionDispatcher != null && executionDispatcher.supportsSpecializedExecution(job)) {
            return executionDispatcher.tryExecute(job, () -> worker.runById(job.jobId()))
                    ? RunnableJobExecution.DISPATCHED
                    : RunnableJobExecution.SKIPPED;
        }
        return worker.runById(job.jobId())
                ? RunnableJobExecution.EXECUTED
                : RunnableJobExecution.SKIPPED;
    }

    private enum RunnableJobExecution {
        SKIPPED,
        DISPATCHED,
        EXECUTED
    }

    public int expireTimedOutWaitingJobs(int maxJobs) {
        return worker.expireTimedOutWaitingJobs(maxJobs);
    }
}
