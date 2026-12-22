package io.saasforge.retention.application;

import io.saasforge.retention.adapter.metrics.DataRetentionMetrics;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.core.RetentionRunRequest;
import io.saasforge.retention.core.RetentionResourceScope;
import io.saasforge.retention.port.RetentionAppProvider;
import io.saasforge.security.ExecutionScope;
import io.saasforge.retention.core.RetentionRunSummary;
import io.saasforge.retention.core.RetentionTargetSummary;
import io.saasforge.retention.core.RetentionTenantPage;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.retention.port.RetentionPhysicalCleanupGuard;
import io.saasforge.retention.port.RetentionReferenceGuard;
import io.saasforge.retention.port.RetentionTenantProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class RetentionCleanupCoordinator {

    private static final Logger log = LoggerFactory.getLogger(RetentionCleanupCoordinator.class);
    private static final String TARGET_FAILURE_CODE = "DATA_RETENTION_TARGET_FAILED";

    private final RetentionPolicyRegistry policies;
    private final RetentionTenantProvider tenants;
    private final RetentionAppProvider apps;
    private final RetentionHoldLookup holds;
    private final List<RetentionReferenceGuard> guards;
    private final DataRetentionProperties properties;
    private final Clock clock;
    private final TransactionTemplate requiresNew;
    private final DataRetentionMetrics metrics;
    private final RetentionExecutionLock executionLock;
    private final RetentionScanProgressStore progress;

    public RetentionCleanupCoordinator(
            RetentionPolicyRegistry policies,
            RetentionTenantProvider tenants,
            RetentionAppProvider apps,
            RetentionHoldLookup holds,
            List<RetentionReferenceGuard> guards,
            DataRetentionProperties properties,
            Clock clock,
            PlatformTransactionManager transactionManager,
            DataRetentionMetrics metrics,
            RetentionExecutionLock executionLock,
            RetentionScanProgressStore progress
    ) {
        this.policies = Objects.requireNonNull(policies, "policies must not be null");
        this.tenants = Objects.requireNonNull(tenants, "tenants must not be null");
        this.apps = Objects.requireNonNull(apps, "apps must not be null");
        this.holds = Objects.requireNonNull(holds, "holds must not be null");
        this.guards = List.copyOf(Objects.requireNonNull(guards, "guards must not be null"));
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.properties.validate();
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.requiresNew = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager must not be null")
        );
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.executionLock = Objects.requireNonNull(executionLock, "executionLock must not be null");
        this.progress = Objects.requireNonNull(progress, "progress must not be null");
    }

    public RetentionRunSummary run(RetentionRunRequest request, ExecutionScope scope, Long sourceAppId, Long currentJobId) {
        Objects.requireNonNull(request, "request must not be null");
        validateScope(scope, sourceAppId);
        RetentionJobExecution execution = progress.execution(scope, sourceAppId, currentJobId);
        return executeRun(request, execution);
    }

    public RetentionRunSummary run(RetentionRunRequest request, io.saasforge.asynctask.core.AsyncJob claimedJob) {
        Objects.requireNonNull(claimedJob, "claimedJob must not be null");
        RetentionJobExecution execution = new RetentionJobExecution(claimedJob.executionScope(), claimedJob.tenantId(), claimedJob.sourceAppId(),
                claimedJob.jobId(), claimedJob.attempts(), claimedJob.createdAt(), claimedJob.timeoutAt(), claimedJob.startedAt());
        return executeRun(request, execution);
    }

    private static void validateScope(ExecutionScope scope, Long appId) {
        Objects.requireNonNull(scope, "executionScope must not be null");
        if (scope == ExecutionScope.APP && (appId == null || appId <= 0) || scope == ExecutionScope.PLATFORM && appId != null) {
            throw new IllegalArgumentException("retention execution scope and source App disagree");
        }
    }

    private RetentionRunSummary executeRun(RetentionRunRequest request, RetentionJobExecution execution) {
        List<RetentionCleanupContributor> selected = policies.selected(request.targetCodes());
        Instant chunkStartedAt = clock.instant();
        RunAccumulator run = new RunAccumulator(request.dryRun(), chunkStartedAt, execution.runNow(), chunkDeadline(chunkStartedAt, execution), selected);
        Map<String, RetentionScanProgressStore.Position> checkpoints = new LinkedHashMap<>();
        for (RetentionCleanupContributor contributor : selected) {
            var position = request.dryRun() ? RetentionScanProgressStore.Position.initial() : progress.load(execution, contributor.targetCode());
            checkpoints.put(contributor.targetCode(), position);
            run.targets.get(contributor.resourceTargetCode()).add(position.summary());
            run.candidateCount += position.summary().candidateCount();
            run.deletedCount += position.summary().deletedCount();
            run.heldCount += position.summary().heldCount();
            run.blockedCount += position.summary().blockedCount();
            run.tenantCount = Math.max(run.tenantCount, position.tenantCount());
        }
        Set<String> failedResources = new HashSet<>();
        for (RetentionCleanupContributor contributor : selected) {
            if (failedResources.contains(contributor.resourceTargetCode())) { continue; }
            var checkpoint = checkpoints.get(contributor.targetCode());
            if (checkpoint.stageCompleted()) { continue; }
            if (budgetExhausted(run, run.startedAt)) { run.truncated = true; break; }
            try {
                cleanupStage(request, execution, contributor, checkpoint, run);
            } catch (RuntimeException ex) {
                if (ex instanceof ChunkBudgetExhaustedException
                        || ex instanceof org.springframework.dao.QueryTimeoutException
                        || ex instanceof org.springframework.transaction.TransactionTimedOutException
                        || !clock.instant().isBefore(run.deadline)) {
                    run.truncated = true;
                    break;
                }
                failedResources.add(contributor.resourceTargetCode());
                run.targets.get(contributor.resourceTargetCode()).fail(TARGET_FAILURE_CODE);
                log.warn("dataRetentionTargetFailed target={} errorType={}", contributor.targetCode(), ex.getClass().getSimpleName());
            }
            if (run.truncated) { break; }
        }
        RetentionRunSummary summary = run.toSummary(clock.instant());
        metrics.recordRun(summary.failedTargetCount() > 0 ? "partial_failure" : summary.truncated() ? "truncated" : "success", request.dryRun());
        return summary;
    }

    private Instant chunkDeadline(Instant chunkStartedAt, RetentionJobExecution execution) {
        Instant configuredDeadline = chunkStartedAt.plus(properties.getMaxRuntime());
        if (execution.timeoutAt() == null) { return configuredDeadline; }
        Duration leaseRemaining = Duration.between(chunkStartedAt, execution.timeoutAt());
        if (leaseRemaining.isNegative() || leaseRemaining.isZero()) { return chunkStartedAt; }
        Duration reserve = leaseRemaining.dividedBy(10);
        if (reserve.compareTo(Duration.ofSeconds(5)) > 0) { reserve = Duration.ofSeconds(5); }
        Instant leaseDeadline = execution.timeoutAt().minus(reserve);
        return leaseDeadline.isBefore(configuredDeadline) ? leaseDeadline : configuredDeadline;
    }

    private void cleanupStage(RetentionRunRequest request, RetentionJobExecution execution, RetentionCleanupContributor contributor,
            RetentionScanProgressStore.Position initial, RunAccumulator run) {
        RetentionPolicyView policy = policies.policy(contributor.targetCode());
        RetentionScanProgressStore.Position position = initial;
        if (contributor.resourceScope() != RetentionResourceScope.APP && execution.executionScope() == ExecutionScope.APP) {
            savePosition(request, execution, contributor.targetCode(), completed(position), run);
            return;
        }
        if (contributor.resourceScope() == RetentionResourceScope.PLATFORM) {
            if (position.sourceAppId() != null || position.afterTenantId() != null
                    || position.tenantId() != null && !execution.tenantId().equals(position.tenantId())) {
                throw new IllegalStateException("platform retention checkpoint scope does not match the cleanup job");
            }
            run.tenantCount = Math.max(run.tenantCount, 1);
            cleanupShard(request, execution, contributor, policy, position, run, execution.tenantId(), null, 1, true);
            return;
        }
        Long afterTenantId = position.afterTenantId();
        boolean moreTenants;
        do {
            if (budgetExhausted(run, run.startedAt)) { run.truncated = true; return; }
            RetentionTenantPage page = Objects.requireNonNull(tenants.findTenantPage(afterTenantId, properties.getTenantPageSize()), "tenant provider returned null");
            validateTenantPage(page);
            for (Long tenantId : page.tenantIds()) {
                if (budgetExhausted(run, run.startedAt)) { run.truncated = true; return; }
                boolean resumingTenant = Objects.equals(position.tenantId(), tenantId);
                long tenantCount = position.tenantCount() + (resumingTenant ? 0 : 1);
                run.tenantCount = Math.max(run.tenantCount, tenantCount);
                List<Long> appIds = contributor.resourceScope() == RetentionResourceScope.TENANT
                        ? java.util.Collections.singletonList(null)
                        : execution.executionScope() == ExecutionScope.APP ? List.of(execution.sourceAppId()) : registeredAppIds(tenantId);
                for (Long appId : appIds) {
                    if (resumingTenant && position.sourceAppId() != null && appId != null && appId < position.sourceAppId()) { continue; }
                    boolean resumingShard = resumingTenant && Objects.equals(position.sourceAppId(), appId);
                    if (resumingShard && position.shardCompleted()) { continue; }
                    position = cleanupShard(request, execution, contributor, policy, position, run, tenantId, appId, tenantCount, false);
                    if (run.truncated) { return; }
                }
                position = new RetentionScanProgressStore.Position(tenantId, null, null, null, false, false, tenantCount, position.summary());
                savePosition(request, execution, contributor.targetCode(), position, run);
            }
            moreTenants = page.hasMore();
            if (moreTenants && Objects.equals(afterTenantId, page.nextAfterTenantId())) {
                throw new IllegalStateException("retention tenant cursor did not advance");
            }
            afterTenantId = page.nextAfterTenantId();
        } while (moreTenants);
        savePosition(request, execution, contributor.targetCode(), completed(position), run);
    }

    private RetentionScanProgressStore.Position cleanupShard(RetentionRunRequest request, RetentionJobExecution execution,
            RetentionCleanupContributor contributor, RetentionPolicyView policy, RetentionScanProgressStore.Position position,
            RunAccumulator run, Long tenantId, Long appId, long tenantCount, boolean finalShard) {
        RetentionCursor cursor = Objects.equals(position.tenantId(), tenantId) && Objects.equals(position.sourceAppId(), appId)
                ? position.cursor() : null;
        RetentionCleanupContext context = new RetentionCleanupContext(tenantId, appId, execution.jobId(), execution.runNow(),
                policy.recordDeadline() ? execution.runNow() : execution.runNow().minus(policy.defaultAge()),
                request.dryRun(), contributor.resourceScope());
        boolean moreCandidates;
        do {
            if (budgetExhausted(run, run.startedAt)) { run.truncated = true; return position; }
            int limit = (int) Math.min(properties.getBatchSize(), properties.getMaxRowsPerRun() - run.scannedThisChunk);
            RetentionCursor previous = cursor;
            var previousPosition = position;
            long batchStarted = System.nanoTime();
            BatchOutcome outcome = request.dryRun()
                    ? processBatch(contributor, context, policy, previous, limit, run, null, null)
                    : inBudgetTransaction(run, status -> {
                        var lockedJob = progress.lockExecution(execution);
                        executionLock.lockResource(tenantId, appId, contributor.resourceTargetCode());
                        if (budgetExhausted(run, run.startedAt)) { run.truncated = true; return null; }
                        var batch = processBatch(contributor, context, policy, previous, limit, run, execution, lockedJob);
                        progress.save(execution, contributor.targetCode(),
                                advanced(previousPosition, tenantId, appId, tenantCount, batch, finalShard), clock.instant());
                        return batch;
                    });
            if (outcome == null) { return position; }
            position = advanced(position, tenantId, appId, tenantCount, outcome, finalShard);
            accumulate(contributor, policy, outcome, run, batchStarted);
            moreCandidates = outcome.batch().hasMore();
            cursor = outcome.batch().nextCursor();
        } while (moreCandidates);
        return position;
    }

    private void savePosition(RetentionRunRequest request, RetentionJobExecution execution, String stageCode, RetentionScanProgressStore.Position position, RunAccumulator run) {
        if (!request.dryRun()) {
            inBudgetTransaction(run, status -> {
                progress.lockExecution(execution);
                progress.save(execution, stageCode, position, clock.instant());
                return null;
            });
        }
    }

    private <T> T inBudgetTransaction(RunAccumulator run, org.springframework.transaction.support.TransactionCallback<T> action) {
        Duration remaining = Duration.between(clock.instant(), run.deadline);
        if (remaining.isNegative() || remaining.isZero()) { throw new ChunkBudgetExhaustedException(); }
        TransactionTemplate transaction = new TransactionTemplate(requiresNew.getTransactionManager());
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setTimeout(Math.toIntExact(Math.max(1L, remaining.toSeconds() + (remaining.getNano() == 0 ? 0 : 1))));
        return transaction.execute(status -> {
            Duration beforeLock = Duration.between(clock.instant(), run.deadline);
            if (beforeLock.isNegative() || beforeLock.isZero()) { throw new ChunkBudgetExhaustedException(); }
            executionLock.configureTimeout(beforeLock);
            return action.doInTransaction(status);
        });
    }

    private static final class ChunkBudgetExhaustedException extends RuntimeException { }

    private static RetentionScanProgressStore.Position completed(RetentionScanProgressStore.Position position) {
        return new RetentionScanProgressStore.Position(position.afterTenantId(), null, null, null, false, true,
                position.tenantCount(), position.summary());
    }

    private static RetentionScanProgressStore.Position advanced(RetentionScanProgressStore.Position previous, Long tenantId,
            Long appId, long tenantCount, BatchOutcome batch, boolean finalShard) {
        var summary = previous.summary();
        boolean shardCompleted = !batch.batch().hasMore();
        return new RetentionScanProgressStore.Position(previous.afterTenantId(), tenantId, appId, batch.batch().nextCursor(),
                shardCompleted, finalShard && shardCompleted, tenantCount, new RetentionTargetSummary(
                summary.candidateCount() + batch.batch().candidates().size(),
                summary.deletedCount() + batch.mutation().deletedCount(), summary.heldCount() + batch.heldCount(),
                summary.blockedCount() + batch.blockedCount(), false, null));
    }

    private BatchOutcome processBatch(RetentionCleanupContributor contributor, RetentionCleanupContext context,
            RetentionPolicyView policy, RetentionCursor cursor, int limit, RunAccumulator run,
            RetentionJobExecution execution, RetentionScanProgressStore.LockedJob lockedJob) {
        RetentionCandidateBatch batch = contributor.findCandidates(context, cursor, limit);
        validateBatch(contributor, batch, cursor, limit);
        List<Long> candidateIds = batch.candidates().stream().map(RetentionCandidate::resourceId).toList();
        run.candidateCount += candidateIds.size();
        run.scannedThisChunk += candidateIds.size();
        run.targets.get(contributor.resourceTargetCode()).candidateCount += candidateIds.size();
        if (!clock.instant().isBefore(run.deadline)) { throw new ChunkBudgetExhaustedException(); }
        Set<Long> candidateSet = new LinkedHashSet<>(candidateIds);
        Set<Long> held = contributor.supportsHolds() ? intersection(candidateSet, holds.heldResourceIds(context, contributor.resourceTargetCode(), Set.copyOf(candidateSet), clock.instant())) : Set.of();
        Set<Long> guardCandidates = new LinkedHashSet<>(candidateSet);
        guardCandidates.removeAll(held);
        Set<Long> blocked = blockedIds(contributor.targetCode(), context.tenantId(), guardCandidates, clock.instant());
        List<Long> allowed = candidateIds.stream().filter(id -> !held.contains(id) && !blocked.contains(id)).toList();
        if (!clock.instant().isBefore(run.deadline)) { throw new ChunkBudgetExhaustedException(); }
        RetentionMutationResult mutation = RetentionMutationResult.deleted(0);
        if (!context.dryRun() && !allowed.isEmpty()) {
            // Checkpoints can retain a missing start. Inherited physical authority needs the recorded start.
            if (lockedJob != null && execution.startedAt() != null && context.resourceScope() == RetentionResourceScope.APP) {
                try (var lock = new LockedBatch(context, contributor.resourceTargetCode(), allowed, execution, lockedJob, run.deadline)) {
                    mutation = contributor.apply(context, policy.action(), allowed, lock);
                }
            } else {
                mutation = contributor.apply(context, policy.action(), allowed);
            }
        }
        validateMutation(mutation, allowed.size());
        return new BatchOutcome(batch, held.size(), blocked.size(), allowed.size(), mutation);
    }

    static final class LockedBatch implements RetentionPhysicalCleanupGuard.BatchLock, TransactionSynchronization, AutoCloseable {
        final RetentionJobExecution execution;
        final RetentionScanProgressStore.LockedJob job;
        final Instant deadline;
        private final RetentionCleanupContext context;
        private final String target;
        private final Set<Long> allowed;
        private boolean active = true;

        private LockedBatch(RetentionCleanupContext context, String target, List<Long> allowed,
                RetentionJobExecution execution, RetentionScanProgressStore.LockedJob job, Instant chunkDeadline) {
            this.context = context;
            this.target = target;
            this.allowed = Set.copyOf(allowed);
            this.execution = execution;
            this.job = job;
            this.deadline = job.timeoutAt() != null && job.timeoutAt().isBefore(chunkDeadline) ? job.timeoutAt() : chunkDeadline;
            TransactionSynchronizationManager.registerSynchronization(this);
        }

        boolean owns(RetentionCleanupContext context, String target, Long resourceId) {
            return active && this.context == context && this.target.equals(target) && allowed.contains(resourceId)
                    && TransactionSynchronizationManager.isActualTransactionActive()
                    && TransactionSynchronizationManager.isSynchronizationActive()
                    && TransactionSynchronizationManager.getSynchronizations().contains(this);
        }

        @Override public void close() {
            active = false;
        }
    }

    private void accumulate(RetentionCleanupContributor contributor, RetentionPolicyView policy, BatchOutcome outcome,
            RunAccumulator run, long batchStarted) {
        MutableTargetSummary target = run.targets.get(contributor.resourceTargetCode());
        run.heldCount += outcome.heldCount(); target.heldCount += outcome.heldCount();
        run.blockedCount += outcome.blockedCount(); target.blockedCount += outcome.blockedCount();
        run.deletedCount += outcome.mutation().deletedCount(); target.deletedCount += outcome.mutation().deletedCount();
        metrics.recordHeld(contributor.resourceTargetCode(), outcome.heldCount());
        metrics.recordBlocked(contributor.resourceTargetCode(), "reference", outcome.blockedCount());
        metrics.recordRows(contributor.resourceTargetCode(), policy.action(), run.dryRun ? "dry_run" : "applied",
                run.dryRun ? outcome.allowedCount() : outcome.mutation().mutatedCount());
        metrics.recordBatchDuration(contributor.resourceTargetCode(), policy.action(), Duration.ofNanos(System.nanoTime() - batchStarted));
    }

    private record BatchOutcome(RetentionCandidateBatch batch, int heldCount, int blockedCount, int allowedCount,
                                RetentionMutationResult mutation) { }

    private Set<Long> blockedIds(String targetCode, Long tenantId, Set<Long> candidateIds, Instant now) {
        if (candidateIds.isEmpty()) {
            return Set.of();
        }
        Set<Long> blocked = new LinkedHashSet<>();
        for (RetentionReferenceGuard guard : guards) {
            if (guard.supports(targetCode)) {
                blocked.addAll(intersection(
                        candidateIds,
                        guard.blockedResourceIds(tenantId, Set.copyOf(candidateIds), now)
                ));
            }
        }
        return Set.copyOf(blocked);
    }

    private boolean budgetExhausted(RunAccumulator run, Instant startedAt) {
        return run.scannedThisChunk >= properties.getMaxRowsPerRun()
                || !clock.instant().isBefore(run.deadline);
    }

    private List<Long> registeredAppIds(Long tenantId) {
        List<Long> appIds = Objects.requireNonNull(apps.findAppIds(tenantId), "app provider returned null");
        if (appIds.stream().anyMatch(id -> id == null || id <= 0)
                || appIds.size() != new HashSet<>(appIds).size()) {
            throw new IllegalStateException("app provider must return distinct positive registered App IDs");
        }
        return appIds.stream().sorted().toList();
    }

    private void validateTenantPage(RetentionTenantPage page) {
        if (page.tenantIds().size() > properties.getTenantPageSize()) {
            throw new IllegalStateException("retention tenant provider exceeded requested page size");
        }
    }

    private static void validateBatch(
            RetentionCleanupContributor contributor,
            RetentionCandidateBatch batch,
            RetentionCursor previousCursor,
            int limit
    ) {
        Objects.requireNonNull(batch, "retention contributor returned null batch");
        if (batch.candidates().size() > limit) {
            throw new IllegalStateException("retention contributor exceeded requested batch size");
        }
        if (batch.candidates().stream().anyMatch(candidate -> candidate.action() != contributor.policy().action())) {
            throw new IllegalStateException("retention candidate action must match contributor policy");
        }
        Set<Long> ids = new HashSet<>();
        if (batch.candidates().stream().map(RetentionCandidate::resourceId).anyMatch(id -> !ids.add(id))) {
            throw new IllegalStateException("retention candidate batch contains duplicate resource IDs");
        }
        if (batch.hasMore() && batch.nextCursor().equals(previousCursor)) {
            throw new IllegalStateException("retention candidate cursor did not advance");
        }
    }

    private static void validateMutation(RetentionMutationResult mutation, int allowedCount) {
        if (mutation == null) {
            throw new IllegalStateException("retention contributor returned null mutation result");
        }
        if (mutation.mutatedCount() > allowedCount) {
            throw new IllegalStateException("retention contributor mutated more rows than allowed");
        }
    }

    private static Set<Long> intersection(Set<Long> candidates, Set<Long> returned) {
        if (returned == null || returned.isEmpty()) {
            return Set.of();
        }
        Set<Long> intersection = new LinkedHashSet<>(returned);
        intersection.retainAll(candidates);
        return Set.copyOf(intersection);
    }

    private static final class RunAccumulator {

        private final boolean dryRun;
        private final Instant startedAt;
        private final Instant scanStartedAt;
        private final Instant deadline;
        private final Map<String, MutableTargetSummary> targets = new LinkedHashMap<>();
        private long tenantCount;
        private long candidateCount;
        private long scannedThisChunk;
        private long deletedCount;
        private long heldCount;
        private long blockedCount;
        private boolean truncated;

        private RunAccumulator(
                boolean dryRun,
                Instant startedAt,
                Instant scanStartedAt,
                Instant deadline,
                List<RetentionCleanupContributor> contributors
        ) {
            this.dryRun = dryRun;
            this.startedAt = startedAt;
            this.scanStartedAt = scanStartedAt;
            this.deadline = deadline;
            contributors.forEach(contributor -> targets.computeIfAbsent(contributor.resourceTargetCode(), ignored -> new MutableTargetSummary()));
        }

        private RetentionRunSummary toSummary(Instant finishedAt) {
            Map<String, RetentionTargetSummary> immutableTargets = new LinkedHashMap<>();
            targets.forEach((target, summary) -> immutableTargets.put(target, summary.toSummary()));
            long failedTargetCount = immutableTargets.values().stream().filter(RetentionTargetSummary::failed).count();
            return new RetentionRunSummary(
                    dryRun,
                    scanStartedAt,
                    finishedAt,
                    tenantCount,
                    candidateCount,
                    deletedCount,
                    heldCount,
                    blockedCount,
                    failedTargetCount,
                    truncated,
                    immutableTargets
            );
        }
    }

    private static final class MutableTargetSummary {

        private long candidateCount;
        private long deletedCount;
        private long heldCount;
        private long blockedCount;
        private boolean failed;
        private String errorCode;

        private void add(RetentionTargetSummary summary) {
            candidateCount += summary.candidateCount();
            deletedCount += summary.deletedCount();
            heldCount += summary.heldCount();
            blockedCount += summary.blockedCount();
        }

        private void fail(String stableErrorCode) {
            failed = true;
            errorCode = stableErrorCode;
        }

        private RetentionTargetSummary toSummary() {
            return new RetentionTargetSummary(
                    candidateCount,
                    deletedCount,
                    heldCount,
                    blockedCount,
                    failed,
                    errorCode
            );
        }
    }
}
