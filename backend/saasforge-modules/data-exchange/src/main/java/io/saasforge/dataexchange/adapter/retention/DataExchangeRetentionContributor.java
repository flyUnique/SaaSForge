package io.saasforge.dataexchange.adapter.retention;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.importing.DataExchangeImportApplicationService;
import io.saasforge.dataexchange.application.job.DataExchangeJobQueryService;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionCandidate;
import io.saasforge.retention.core.RetentionCandidateBatch;
import io.saasforge.retention.core.RetentionCleanupContext;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.retention.core.RetentionMutationResult;
import io.saasforge.retention.core.RetentionPolicyView;
import io.saasforge.retention.port.RetentionCleanupContributor;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public final class DataExchangeRetentionContributor implements RetentionCleanupContributor {

    public static final Set<String> JOB_TYPES = Set.of(
            DataExchangeExportApplicationService.JOB_TYPE,
            DataExchangeImportApplicationService.JOB_TYPE
    );
    public static final Set<AsyncJobStatus> TERMINAL_STATUSES = Set.of(
            AsyncJobStatus.SUCCEEDED,
            AsyncJobStatus.FAILED,
            AsyncJobStatus.TIMEOUT,
            AsyncJobStatus.CANCELLED
    );
    private static final Set<ExchangeFileRole> JOB_FILE_ROLES = Set.of(
            ExchangeFileRole.IMPORT_SOURCE,
            ExchangeFileRole.EXPORT_RESULT,
            ExchangeFileRole.IMPORT_ERROR_REPORT
    );
    private static final RetentionPolicyView POLICY = new RetentionPolicyView(
            "data-exchange-job",
            850,
            RetentionAction.DELETE,
            Duration.ofDays(365),
            Duration.ofDays(1),
            false
    );

    private final AsyncJobRepository jobs;
    private final ExchangeFilePort files;
    private final AsyncJobControlService control;
    private final Supplier<DataExchangeExportAcceptanceRetention> exportAcceptances;

    public DataExchangeRetentionContributor(
            AsyncJobRepository jobs,
            ExchangeFilePort files,
            AsyncJobControlService control,
            Supplier<DataExchangeExportAcceptanceRetention> exportAcceptances
    ) {
        this.jobs = Objects.requireNonNull(jobs, "jobs must not be null");
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.control = Objects.requireNonNull(control, "control must not be null");
        this.exportAcceptances = Objects.requireNonNull(exportAcceptances);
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
    public RetentionCandidateBatch findCandidates(
            RetentionCleanupContext context,
            RetentionCursor cursor,
            int limit
    ) {
        Objects.requireNonNull(context, "context must not be null");
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<AsyncJob> rows = jobs.findRetentionCandidates(
                context.tenantId(), context.sourceAppId(),
                JOB_TYPES,
                TERMINAL_STATUSES,
                context.cutoff(),
                cursor == null ? null : cursor.eligibleAt(),
                cursor == null ? null : cursor.resourceId(),
                limit,
                context.currentJobId()
        );
        if (rows.isEmpty()) {
            return RetentionCandidateBatch.empty();
        }
        List<RetentionCandidate> candidates = rows.stream()
                .map(job -> new RetentionCandidate(job.jobId(), RetentionAction.DELETE, job.finishedAt()))
                .toList();
        AsyncJob last = rows.getLast();
        return new RetentionCandidateBatch(
                candidates,
                new RetentionCursor(last.finishedAt(), last.jobId()),
                rows.size() == limit
        );
    }

    @Override
    public RetentionMutationResult apply(
            RetentionCleanupContext context,
            RetentionAction action,
            List<Long> resourceIds
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(resourceIds, "resourceIds must not be null");
        if (action != RetentionAction.DELETE) {
            throw new IllegalArgumentException("data exchange retention only supports DELETE");
        }
        long deleted = 0;
        for (Long resourceId : resourceIds) {
            AsyncJob job = jobs.findById(context.tenantId(), context.sourceAppId(), resourceId).orElse(null);
            if (!eligible(job, context)) {
                continue;
            }
            files.deleteJobFiles(
                    context.tenantId(),
                    context.sourceAppId(),
                    resourceId,
                    JOB_FILE_ROLES,
                    "data_retention_cleanup"
            );
            var acceptance = exportAcceptances.get();
            if (DataExchangeExportApplicationService.JOB_TYPE.equals(job.jobType()) && acceptance != null
                    && !acceptance.canDelete(context.tenantId(), context.sourceAppId(), resourceId)) {
                continue; // Commit the tombstone so File retention can finish the original physical cleanup.
            }
            if (control.deleteTerminal(context.tenantId(), context.sourceAppId(), resourceId)) {
                deleted += 1;
            }
        }
        return RetentionMutationResult.deleted(deleted);
    }

    private static boolean eligible(AsyncJob job, RetentionCleanupContext context) {
        return job != null
                && context.sourceAppId().equals(job.sourceAppId())
                && !job.jobId().equals(context.currentJobId())
                && DataExchangeJobQueryService.isDataExchangeJobType(job.jobType())
                && TERMINAL_STATUSES.contains(job.status())
                && job.finishedAt() != null
                && !job.finishedAt().isAfter(context.cutoff());
    }
}
