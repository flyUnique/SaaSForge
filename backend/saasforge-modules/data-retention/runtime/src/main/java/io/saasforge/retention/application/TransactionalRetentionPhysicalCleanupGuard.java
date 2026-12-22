package io.saasforge.retention.application;

import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.port.RetentionHoldLookup;
import io.saasforge.retention.port.RetentionPhysicalCleanupGuard;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** REQUIRED joins the coordinator's existing resource lock instead of taking it on a second connection. */
public final class TransactionalRetentionPhysicalCleanupGuard implements RetentionPhysicalCleanupGuard {
    private final RetentionExecutionLock executionLock;
    private final RetentionHoldLookup holds;
    private final Clock clock;
    private final TransactionTemplate serialized;
    private final TransactionTemplate outsideTransaction;

    public TransactionalRetentionPhysicalCleanupGuard(RetentionExecutionLock executionLock,
            RetentionHoldLookup holds, Clock clock, PlatformTransactionManager manager) {
        this.executionLock = Objects.requireNonNull(executionLock);
        this.holds = Objects.requireNonNull(holds);
        this.clock = Objects.requireNonNull(clock);
        this.serialized = new TransactionTemplate(manager);
        this.outsideTransaction = new TransactionTemplate(manager);
        this.outsideTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }

    @Override
    public boolean executeIfNotHeld(RetentionCleanupContext context, String resourceTargetCode,
            Long resourceId, BooleanSupplier action) {
        return execute(context, resourceTargetCode, resourceId, action, false);
    }

    @Override
    public boolean tryExecuteIfNotHeld(RetentionCleanupContext context, String resourceTargetCode,
            Long resourceId, BooleanSupplier action) {
        return execute(context, resourceTargetCode, resourceId, action, true);
    }

    @Override
    public boolean executeWithProof(RetentionCleanupContext context, String resourceTargetCode, Long resourceId,
            Long originalAppId, BatchLock batchLock, Predicate<Proof> action) {
        Objects.requireNonNull(action);
        if (originalAppId == null || originalAppId <= 0
                || !(batchLock instanceof RetentionCleanupCoordinator.LockedBatch batch)
                || !batch.owns(context, resourceTargetCode, resourceId)) {
            throw new IllegalStateException("Exact active retention batch required for physical cleanup");
        }
        if (held(context, resourceTargetCode, resourceId)) return false;
        return Boolean.TRUE.equals(outsideTransaction.execute(status -> {
            if (originalAppId.equals(context.sourceAppId())) {
                return withProof(batch, context, resourceTargetCode, resourceId, originalAppId, action);
            }
            var original = new RetentionCleanupContext(context.tenantId(), originalAppId, context.currentJobId(),
                    context.now(), context.cutoff(), false, context.resourceScope());
            return tryExecuteIfNotHeld(original, resourceTargetCode, resourceId,
                    () -> withProof(batch, context, resourceTargetCode, resourceId, originalAppId, action));
        }));
    }

    private boolean withProof(RetentionCleanupCoordinator.LockedBatch batch, RetentionCleanupContext context,
            String target, Long resourceId, Long originalAppId, Predicate<Proof> action) {
        if (!batch.deadline.isAfter(clock.instant())) throw new IllegalStateException("Retention cleanup budget elapsed");
        var proof = new ActiveProof(batch, context, target, resourceId, originalAppId);
        try {
            return action.test(proof);
        } finally {
            proof.active = false;
        }
    }

    /** Validate the capability without locking the Job or either suspended Hold transaction again. */
    public static VerifiedJob requireProof(Proof proof, Long jobId, Long tenantId, Long deletingAppId, Long originalAppId,
            String target, Long resourceId, Instant now) {
        var active = activeProof(proof, jobId, tenantId, deletingAppId, originalAppId, target, resourceId, now);
        return new VerifiedJob(active.batch.execution, active.batch.job.versionNo(), active.batch.deadline);
    }

    /** A single physical callback can admit one effect. A subsequent cleanup attempt needs a fresh proof. */
    public static void claimProof(Proof proof, Long jobId, Long tenantId, Long deletingAppId, Long originalAppId,
            String target, Long resourceId, Instant now) {
        var active = activeProof(proof, jobId, tenantId, deletingAppId, originalAppId, target, resourceId, now);
        if (active.claimed) throw new IllegalStateException("Physical retention proof already used");
        active.claimed = true;
    }

    private static ActiveProof activeProof(Proof proof, Long jobId, Long tenantId, Long deletingAppId, Long originalAppId,
            String target, Long resourceId, Instant now) {
        if (!(proof instanceof ActiveProof active) || active.thread != Thread.currentThread() || !active.active
                || !active.batch.deadline.isAfter(now) || !active.context.currentJobId().equals(jobId)
                || !active.context.tenantId().equals(tenantId) || !active.context.sourceAppId().equals(deletingAppId)
                || !active.originalAppId.equals(originalAppId) || !active.target.equals(target)
                || !active.resourceId.equals(resourceId)) {
            throw new IllegalStateException("Exact active physical retention proof required");
        }
        return active;
    }

    public record VerifiedJob(RetentionJobExecution execution, long versionNo, Instant deadline) { }

    private static final class ActiveProof implements Proof {
        private final RetentionCleanupCoordinator.LockedBatch batch;
        private final RetentionCleanupContext context;
        private final String target;
        private final Long resourceId;
        private final Long originalAppId;
        private final Thread thread = Thread.currentThread();
        private boolean active = true;
        private boolean claimed;

        private ActiveProof(RetentionCleanupCoordinator.LockedBatch batch, RetentionCleanupContext context,
                String target, Long resourceId, Long originalAppId) {
            this.batch = batch;
            this.context = context;
            this.target = target;
            this.resourceId = resourceId;
            this.originalAppId = originalAppId;
        }
    }

    private boolean held(RetentionCleanupContext context, String target, Long resourceId) {
        return holds.heldResourceIds(context, target, Set.of(resourceId), clock.instant()).contains(resourceId);
    }

    private boolean execute(RetentionCleanupContext context, String resourceTargetCode,
            Long resourceId, BooleanSupplier action, boolean nonBlocking) {
        Objects.requireNonNull(context);
        Objects.requireNonNull(action);
        if (resourceTargetCode == null || resourceTargetCode.isBlank() || resourceId == null || resourceId <= 0) {
            throw new IllegalArgumentException("physical cleanup requires an exact resource target and ID");
        }
        if (context.dryRun()) return false;
        return Boolean.TRUE.equals(serialized.execute(status -> {
            if (nonBlocking) {
                if (!executionLock.tryLockResource(context.tenantId(), context.sourceAppId(), resourceTargetCode)) return false;
            } else executionLock.lockResource(context.tenantId(), context.sourceAppId(), resourceTargetCode);
            if (held(context, resourceTargetCode, resourceId)) {
                return false;
            }
            // The suspended transaction still owns the advisory lock until the entire action returns.
            return outsideTransaction.execute(ignored -> action.getAsBoolean());
        }));
    }
}
