package io.saasforge.reporting.adapter.retention;

import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportFilePort;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSnapshotStorageType;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.port.RetentionCleanupContributor;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

public final class ReportRuntimeRetentionContributor implements RetentionCleanupContributor {

    private static final RetentionPolicyView POLICY = new RetentionPolicyView(
            "report-runtime", 860, RetentionAction.DELETE,
            Duration.ofDays(2555), Duration.ofDays(365), false
    );

    private final ReportExecutionRepository executions;
    private final ReportResultSnapshotRepository snapshots;
    private final TransactionOperations transactions;
    private final java.util.function.Supplier<ReportFilePort> files;

    public ReportRuntimeRetentionContributor(ReportExecutionRepository executions,
                                             ReportResultSnapshotRepository snapshots,
                                             java.util.function.Supplier<ReportFilePort> files,
                                             TransactionOperations transactions) {
        this.executions = Objects.requireNonNull(executions, "executions");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.files = Objects.requireNonNull(files, "files");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
    }

    @Override
    public io.saasforge.retention.core.RetentionResourceScope resourceScope() {
        return io.saasforge.retention.core.RetentionResourceScope.APP;
    }

    @Override
    public String targetCode() {
        return POLICY.targetCode();
    }

    @Override
    public int order() {
        return POLICY.order();
    }

    @Override
    public RetentionPolicyView policy() {
        return POLICY;
    }

    @Override
    public RetentionCandidateBatch findCandidates(RetentionCleanupContext context,
                                                  RetentionCursor cursor,
                                                  int limit) {
        RetentionCleanupContext requiredContext = Objects.requireNonNull(context, "context");
        requireLimit(limit);
        List<ReportExecution> rows = executions.findRetentionCandidates(
                requiredContext.sourceAppId(),
                requiredContext.tenantId(),
                requiredContext.cutoff(),
                cursor == null ? null : cursor.eligibleAt(),
                cursor == null ? null : cursor.resourceId(),
                limit
        );
        if (rows.isEmpty()) {
            return RetentionCandidateBatch.empty();
        }
        List<RetentionCandidate> candidates = rows.stream()
                .map(row -> new RetentionCandidate(row.id(), RetentionAction.DELETE, row.finishedAt()))
                .toList();
        ReportExecution last = rows.getLast();
        return new RetentionCandidateBatch(
                candidates,
                new RetentionCursor(last.finishedAt(), last.id()),
                rows.size() == limit
        );
    }

    @Override
    public RetentionMutationResult apply(RetentionCleanupContext context,
                                         RetentionAction action,
                                         List<Long> resourceIds) {
        RetentionCleanupContext requiredContext = Objects.requireNonNull(context, "context");
        if (action != RetentionAction.DELETE) {
            throw new IllegalArgumentException("report runtime retention only supports DELETE");
        }
        List<Long> ids = requiredIds(resourceIds);
        if (requiredContext.dryRun()) return RetentionMutationResult.deleted(0);
        RetentionMutationResult result = transactions.execute(status -> applyInTransaction(requiredContext, ids));
        if (result == null) {
            throw new IllegalStateException("report runtime retention transaction returned no result");
        }
        return result;
    }

    private RetentionMutationResult applyInTransaction(RetentionCleanupContext context, List<Long> resourceIds) {
        List<Long> eligible = new ArrayList<>();
        List<Long> fileSnapshotIds = new ArrayList<>();
        for (Long resourceId : resourceIds) {
            ReportExecution execution = executions.findRetentionCandidateForUpdate(
                            context.sourceAppId(), context.tenantId(), resourceId, context.cutoff())
                    .orElse(null);
            if (!eligible(execution, context)) {
                continue;
            }
            ReportResultSnapshot snapshot = snapshots.findByExecutionForUpdate(
                            context.sourceAppId(), context.tenantId(), execution.id())
                    .orElse(null);
            if (snapshot != null && snapshot.createdAt().isAfter(context.cutoff())) {
                continue;
            }
            // The snapshot lock also fences concurrent exports; recheck their references after obtaining it.
            if (executions.findRetentionCandidateForUpdate(context.sourceAppId(), context.tenantId(),
                    resourceId, context.cutoff()).isEmpty()) {
                continue;
            }
            if (snapshot != null && snapshot.storageType() == ReportSnapshotStorageType.FILE_BACKED) {
                files.get().deleteSnapshotPayload(new ReportFilePort.DeleteRequest(context.sourceAppId(),
                        context.tenantId(), snapshot.id(), context.currentJobId()));
                fileSnapshotIds.add(snapshot.id());
            }
            eligible.add(execution.id());
        }
        if (eligible.isEmpty()) {
            return RetentionMutationResult.deleted(0);
        }
        if (!fileSnapshotIds.isEmpty() && snapshots.deleteByIds(context.sourceAppId(), context.tenantId(),
                fileSnapshotIds, context.cutoff()) != fileSnapshotIds.size()) {
            throw new IllegalStateException("report snapshot retention changed while locked");
        }
        snapshots.deleteInlineByExecutionIds(context.sourceAppId(), context.tenantId(), eligible, context.cutoff());
        int deletedExecutions = executions.deleteTerminalWithoutSnapshot(
                context.sourceAppId(), context.tenantId(), eligible, context.cutoff());
        return RetentionMutationResult.deleted(deletedExecutions);
    }

    private static boolean eligible(ReportExecution execution, RetentionCleanupContext context) {
        if (execution == null || !context.sourceAppId().equals(execution.sourceAppId())
                || !context.tenantId().equals(execution.tenantId()) || execution.finishedAt() == null || execution.finishedAt().isAfter(context.cutoff())) {
            return false;
        }
        return execution.status() == ReportExecutionStatus.SUCCEEDED
                || execution.status() == ReportExecutionStatus.FAILED
                || execution.status() == ReportExecutionStatus.CANCELLED;
    }

    private static List<Long> requiredIds(List<Long> resourceIds) {
        if (resourceIds == null || resourceIds.isEmpty()) {
            throw new IllegalArgumentException("resourceIds must not be empty");
        }
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        resourceIds.forEach(id -> ids.add(requireId(id)));
        return List.copyOf(ids);
    }

    private static void requireLimit(int limit) {
        if (limit < 1 || limit > 1000) {
            throw new IllegalArgumentException("invalid retention limit");
        }
    }

    private static Long requireId(Long value) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException("id is required");
        }
        return value;
    }
}
