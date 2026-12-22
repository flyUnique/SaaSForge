package io.saasforge.dataexchange.application.job;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService;
import io.saasforge.dataexchange.application.importing.DataExchangeImportApplicationService;
import io.saasforge.error.ErrorType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.Set;

public final class DataExchangeJobQueryService {

    private static final Logger log = LoggerFactory.getLogger(DataExchangeJobQueryService.class);

    private static final Set<String> DATA_EXCHANGE_JOB_TYPES = Set.of(
            DataExchangeExportApplicationService.JOB_TYPE,
            DataExchangeImportApplicationService.JOB_TYPE
    );

    private final AsyncJobRepository jobs;
    private final AsyncJobControlService jobControl;
    private final DataExchangeMetrics metrics;

    public DataExchangeJobQueryService(
            AsyncJobRepository jobs,
            AsyncJobControlService jobControl,
            DataExchangeMetrics metrics
    ) {
        this.jobs = Objects.requireNonNull(jobs, "jobs must not be null");
        this.jobControl = Objects.requireNonNull(jobControl, "jobControl must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
    }

    public DataExchangeJobView get(SecurityContext context, Long jobId) {
        requirePermission(context, ExchangePermissionCodes.JOB_READ);
        AsyncJob job = requireDataExchangeJob(context.tenantId(), context.appId(), jobId);
        log.info("dataExchangeJobViewed tenantId={} jobId={} jobType={} status={} progressPercent={}",
                context.tenantId(), job.jobId(), job.jobType(), job.status(), job.progressPercent());
        return DataExchangeJobView.from(job);
    }

    public DataExchangeJobPage page(DataExchangeJobPageQuery query) {
        Objects.requireNonNull(query, "query must not be null");
        requirePermission(query.context(), ExchangePermissionCodes.JOB_READ);
        if (query.jobType() != null && !DATA_EXCHANGE_JOB_TYPES.contains(query.jobType())) {
            throw DataExchangeJobException.badRequest(
                    "EXCHANGE_JOB_TYPE_UNSUPPORTED",
                    "unsupported data exchange job type"
            );
        }
        AsyncJobPageQuery asyncQuery = new AsyncJobPageQuery(
                query.context().tenantId(),
                query.context().appId(),
                Set.of(),
                query.jobType(),
                null,
                null,
                query.status(),
                null,
                null,
                null,
                null,
                query.pageNo(),
                query.pageSize()
        );
        AsyncJobPage page = query.jobType() == null
                ? jobs.pageByJobTypes(asyncQuery, DATA_EXCHANGE_JOB_TYPES)
                : jobs.page(asyncQuery);
        var items = page.items().stream()
                .filter(job -> isDataExchangeJobType(job.jobType()))
                .map(DataExchangeJobView::from)
                .toList();
        log.info("dataExchangeJobsListed tenantId={} jobType={} status={} pageNo={} pageSize={} returnedCount={} total={}",
                query.context().tenantId(), query.jobType(), query.status(), query.pageNo(), query.pageSize(),
                items.size(), page.total());
        return new DataExchangeJobPage(items, page.total(), page.pageNo(), page.pageSize());
    }

    public DataExchangeJobView retry(SecurityContext context, Long jobId) {
        requirePermission(context, ExchangePermissionCodes.JOB_RETRY);
        AsyncJob before = requireDataExchangeJob(context.tenantId(), context.appId(), jobId);
        AsyncJob retried = jobControl.retry(before.tenantId(), before.sourceAppId(), before.jobId());
        log.info("dataExchangeJobRetried tenantId={} jobId={} jobType={} previousStatus={} currentStatus={}",
                context.tenantId(), jobId, before.jobType(), before.status(), retried.status());
        return DataExchangeJobView.from(retried);
    }

    public DataExchangeJobView cancel(SecurityContext context, Long jobId) {
        requirePermission(context, ExchangePermissionCodes.JOB_CANCEL);
        AsyncJob before = requireDataExchangeJob(context.tenantId(), context.appId(), jobId);
        AsyncJob cancelled = jobControl.cancel(before.tenantId(), before.sourceAppId(), before.jobId());
        metrics.jobCompleted(cancelled.jobType(), cancelled.status(), outcome(cancelled));
        log.info("dataExchangeJobCancelled tenantId={} jobId={} jobType={} previousStatus={} currentStatus={}",
                context.tenantId(), jobId, before.jobType(), before.status(), cancelled.status());
        return DataExchangeJobView.from(cancelled);
    }

    private AsyncJob requireDataExchangeJob(Long tenantId, Long sourceAppId, Long jobId) {
        AsyncJob job = jobs.findById(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                        Objects.requireNonNull(jobId, "jobId must not be null")
                )
                .orElseThrow(() -> jobNotFound(jobId));
        if (!isDataExchangeJobType(job.jobType())) {
            throw jobNotFound(jobId);
        }
        return job;
    }

    public static boolean isDataExchangeJobType(String jobType) {
        return DATA_EXCHANGE_JOB_TYPES.contains(jobType);
    }

    static ExchangeBusinessOutcome outcome(AsyncJob job) {
        Object value = job.resultPayload().get("businessOutcome");
        if (value == null) {
            return null;
        }
        try {
            return ExchangeBusinessOutcome.valueOf(String.valueOf(value));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static void requirePermission(SecurityContext context, String permissionCode) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.actor().actorType() != PrincipalType.SYS_USER
                || !context.hasPermission(permissionCode)) {
            throw DataExchangeJobException.forbidden(permissionCode);
        }
    }

    private static DataExchangeJobException jobNotFound(Long jobId) {
        return DataExchangeJobException.permanent(
                ErrorType.NOT_FOUND,
                "EXCHANGE_JOB_NOT_FOUND",
                "data exchange job not found: " + jobId
        );
    }
}
