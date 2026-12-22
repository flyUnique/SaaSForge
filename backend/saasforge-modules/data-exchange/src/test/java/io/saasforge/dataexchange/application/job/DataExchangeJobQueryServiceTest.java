package io.saasforge.dataexchange.application.job;

import io.saasforge.dataexchange.support.AsyncJobSnapshots;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DataExchangeJobQueryServiceTest {

    private static final Long TENANT_ID = 101L;
    private static final Instant NOW = Instant.parse("2026-07-16T08:00:00Z");

    private static io.saasforge.asynctask.port.AsyncJobTrigger controlledThreadTrigger() {
        var trigger = org.mockito.Mockito.mock(io.saasforge.asynctask.port.AsyncJobTrigger.class);
        org.mockito.Mockito.when(trigger.supports(AsyncJobTriggerMode.THREAD)).thenReturn(true);
        return trigger;
    }

    @Test
    void returnsMaskedJobViewWithoutRawPayloadOrSensitiveStepResults() {
        RecordingAsyncJobRepository jobs = new RecordingAsyncJobRepository();
        jobs.insert(job(
                9001L,
                "data_exchange_export",
                AsyncJobStatus.SUCCEEDED,
                NOW.minusSeconds(120),
                Map.of(
                        "templateVersionId", "501",
                        "parameters", Map.of("status", "ACTIVE"),
                        "sql", "select * from record",
                        "password", "secret"
                ),
                Map.of(
                        "businessOutcome", "EXPORTED",
                        "resultFileCode", "file_export_001",
                        "rowCount", 12,
                        "signedUrl", "https://download.example.test/private"
                ),
                List.of(AsyncJobStep.succeeded("generate:result", Map.of(
                        "rowCount", 12,
                        "resultFileCode", "file_export_001",
                        "signedUrl", "https://download.example.test/private",
                        "parameters", Map.of("status", "ACTIVE")
                )))
        ));
        DataExchangeJobQueryService service = service(jobs);

        DataExchangeJobView view = service.get(admin(ExchangePermissionCodes.JOB_READ), 9001L);

        assertThat(view.jobId()).isEqualTo(9001L);
        assertThat(jobs.lastSourceAppId).isEqualTo(admin(ExchangePermissionCodes.JOB_READ).appId());
        assertThat(view.statistics())
                .containsEntry("businessOutcome", "EXPORTED")
                .containsEntry("resultFileCode", "file_export_001")
                .containsEntry("rowCount", 12);
        assertThat(view.statistics()).doesNotContainKeys(
                "signedUrl",
                "parameters",
                "sql",
                "password"
        );
        assertThat(view.steps()).singleElement().satisfies(step -> {
            assertThat(step.stepName()).isEqualTo("generate:result");
            assertThat(step.statistics())
                    .containsEntry("rowCount", 12)
                    .containsEntry("resultFileCode", "file_export_001");
            assertThat(step.statistics()).doesNotContainKeys("signedUrl", "parameters");
        });
    }

    @Test
    void returnsMaskedJobViewWithoutRawAsyncErrors() {
        RecordingAsyncJobRepository jobs = new RecordingAsyncJobRepository();
        jobs.insert(job(
                9001L,
                "data_exchange_import",
                AsyncJobStatus.FAILED,
                NOW.minusSeconds(120),
                Map.of("templateVersionId", "501"),
                Map.of(),
                List.of(AsyncJobStep.failed(
                        "validate:rows",
                        "select * from secret_table where password='pw' and objectKey='tenant/101/private.xlsx'"
                ))
        ));
        DataExchangeJobQueryService service = service(jobs);

        DataExchangeJobView view = service.get(admin(ExchangePermissionCodes.JOB_READ), 9001L);

        assertThat(view.lastError()).isNull();
        assertThat(view.steps()).singleElement().satisfies(step -> assertThat(step.errorMessage()).isNull());
    }

    @Test
    void pageWithoutExplicitTypeFiltersBeforePagination() {
        RecordingAsyncJobRepository jobs = new RecordingAsyncJobRepository();
        jobs.insert(job(8001L, "pdf_generate", AsyncJobStatus.SUCCEEDED, NOW.minusSeconds(10), Map.of(), Map.of(), List.of()));
        jobs.insert(job(9001L, "data_exchange_import", AsyncJobStatus.SUCCEEDED, NOW.minusSeconds(20), Map.of(), Map.of(), List.of()));
        DataExchangeJobQueryService service = service(jobs);

        DataExchangeJobPage page = service.page(new DataExchangeJobPageQuery(
                admin(ExchangePermissionCodes.JOB_READ),
                null,
                null,
                1,
                1
        ));

        assertThat(page.total()).isEqualTo(1);
        assertThat(jobs.lastPageQuery.sourceAppId()).isEqualTo(admin(ExchangePermissionCodes.JOB_READ).appId());
        assertThat(page.items()).singleElement().satisfies(item -> assertThat(item.jobId()).isEqualTo(9001L));
    }

    @Test
    void rejectsLegacyRetentionJobType() {
        DataExchangeJobQueryService service = service(new RecordingAsyncJobRepository());

        assertThatThrownBy(() -> service.page(new DataExchangeJobPageQuery(
                admin(ExchangePermissionCodes.JOB_READ),
                "data_exchange_retention_cleanup",
                null,
                1,
                20
        )))
                .isInstanceOfSatisfying(
                        DataExchangeJobException.class,
                        exception -> assertThat(exception.errorCode()).isEqualTo("EXCHANGE_JOB_TYPE_UNSUPPORTED")
                );
        assertThat(DataExchangeJobQueryService.isDataExchangeJobType("data_exchange_retention_cleanup"))
                .isFalse();
    }

    @Test
    void retryAndCancelOnlyOperateOnDataExchangeJobsInCurrentTenant() {
        RecordingAsyncJobRepository jobs = new RecordingAsyncJobRepository();
        jobs.insert(job(9001L, "data_exchange_import", AsyncJobStatus.FAILED, NOW.minusSeconds(60), Map.of(), Map.of(), List.of()));
        jobs.insert(job(9002L, "pdf_generate", AsyncJobStatus.FAILED, NOW.minusSeconds(60), Map.of(), Map.of(), List.of()));
        DataExchangeJobQueryService service = service(jobs);

        DataExchangeJobView retried = service.retry(admin(ExchangePermissionCodes.JOB_RETRY), 9001L);

        assertThat(retried.status()).isEqualTo(AsyncJobStatus.PENDING);
        assertThatThrownBy(() -> service.retry(admin(ExchangePermissionCodes.JOB_RETRY), 9002L))
                .isInstanceOfSatisfying(
                        DataExchangeJobException.class,
                        exception -> assertThat(exception.errorCode()).isEqualTo("EXCHANGE_JOB_NOT_FOUND")
                );
    }

    private static DataExchangeJobQueryService service(RecordingAsyncJobRepository jobs) {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        return new DataExchangeJobQueryService(
                jobs,
                new AsyncJobControlService(jobs, clock, controlledThreadTrigger()),
                DataExchangeMetrics.noop()
        );
    }

    private static AsyncJob job(
            Long jobId,
            String jobType,
            AsyncJobStatus status,
            Instant createdAt,
            Map<String, Object> payload,
            Map<String, Object> resultPayload,
            List<AsyncJobStep> steps
    ) {
        boolean started = status != AsyncJobStatus.PENDING;
        boolean finished = status == AsyncJobStatus.SUCCEEDED
                || status == AsyncJobStatus.FAILED
                || status == AsyncJobStatus.TIMEOUT
                || status == AsyncJobStatus.CANCELLED;
        return AsyncJob.rehydrate(TENANT_ID, 1L, jobId, new AsyncJobRequester(PrincipalType.SYS_USER, 7001L), jobType, "data_exchange_template_version", "501", payload, 3, null, AsyncJobTriggerMode.THREAD, 0, null, "trace-data-exchange", createdAt, steps, status, started ? 1 : 0, status == AsyncJobStatus.SUCCEEDED ? 100 : 40, status == AsyncJobStatus.SUCCEEDED ? "finished" : "running", resultPayload, status == AsyncJobStatus.FAILED ? "failed" : null, createdAt, started ? createdAt.plusSeconds(1) : null, finished ? createdAt.plusSeconds(30) : null, createdAt.plusSeconds(30), 0L);
    }

    private static SecurityContext admin(String permission) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-101", "INTERNAL", "Tenant 101", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                Set.of(),
                Set.of(permission),
                List.<SecurityDataScope>of(),
                "trace-data-exchange"
        );
    }

    private static final class RecordingAsyncJobRepository implements AsyncJobRepository {

        private final Map<Long, AsyncJob> jobs = new LinkedHashMap<>();
        private Long lastSourceAppId;
        private AsyncJobPageQuery lastPageQuery;

        @Override
        public void insert(AsyncJob job) {
            jobs.put(job.jobId(), AsyncJobSnapshots.snapshot(job));
        }

        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            AsyncJob current = jobs.get(job.jobId());
            if (current == null || !java.util.Objects.equals(current.tenantId(), job.tenantId())
                    || !java.util.Objects.equals(current.sourceAppId(), job.sourceAppId())
                    || current.versionNo() != expectedVersionNo) return false;
            jobs.put(job.jobId(), AsyncJobSnapshots.snapshot(job));
            return true;
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return Optional.ofNullable(jobs.get(jobId)).map(AsyncJobSnapshots::snapshot);
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return findById(jobId).filter(job -> job.tenantId().equals(tenantId));
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long sourceAppId, Long jobId) {
            lastSourceAppId = sourceAppId;
            return findById(tenantId, jobId).filter(job -> job.sourceAppId().equals(sourceAppId));
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope scope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return Optional.empty();
        }

        @Override
        public Optional<AsyncJob> findNextRunnable(Instant now) {
            return Optional.empty();
        }

        @Override
        public List<AsyncJob> findRunnable(Instant now, int limit) {
            return List.of();
        }

        @Override
        public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return List.of();
        }

        @Override
        public AsyncJobPage page(AsyncJobPageQuery query) {
            lastPageQuery = query;
            List<AsyncJob> filtered = jobs.values().stream()
                    .filter(job -> job.tenantId().equals(query.tenantId()))
                    .filter(job -> query.jobType() == null || job.jobType().equals(query.jobType()))
                    .filter(job -> query.status() == null || job.status() == query.status())
                    .sorted((left, right) -> {
                        int created = right.createdAt().compareTo(left.createdAt());
                        if (created != 0) {
                            return created;
                        }
                        return right.jobId().compareTo(left.jobId());
                    })
                    .toList();
            int fromIndex = Math.min((query.pageNo() - 1) * query.pageSize(), filtered.size());
            int toIndex = Math.min(fromIndex + query.pageSize(), filtered.size());
            return new AsyncJobPage(filtered.subList(fromIndex, toIndex), filtered.size(), query.pageNo(), query.pageSize());
        }

        @Override
        public AsyncJobPage pageByJobTypes(AsyncJobPageQuery query, Set<String> jobTypes) {
            lastPageQuery = query;
            List<AsyncJob> filtered = jobs.values().stream()
                    .filter(job -> job.tenantId().equals(query.tenantId()))
                    .filter(job -> jobTypes.contains(job.jobType()))
                    .filter(job -> query.status() == null || job.status() == query.status())
                    .sorted((left, right) -> {
                        int created = right.createdAt().compareTo(left.createdAt());
                        if (created != 0) {
                            return created;
                        }
                        return right.jobId().compareTo(left.jobId());
                    })
                    .toList();
            int fromIndex = Math.min((query.pageNo() - 1) * query.pageSize(), filtered.size());
            int toIndex = Math.min(fromIndex + query.pageSize(), filtered.size());
            return new AsyncJobPage(filtered.subList(fromIndex, toIndex), filtered.size(), query.pageNo(), query.pageSize());
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            return jobs.remove(jobId) != null;
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(
            Long tenantId,
            Long sourceAppId,
            String jobType,
            String bizType,
            String bizId
    ) {
            return java.util.Optional.empty();
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(
            Long tenantId,
            String jobType,
            String bizType,
            java.util.Collection<String> bizIds
    ) {
            return java.util.List.of();
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new AssertionError("Unused async capability: findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimRunnable");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) {
            throw new AssertionError("Unused async capability: claimById");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimWaitingTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimRunningTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            return page(query);
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(
            Long tenantId,
            Long sourceAppId,
            java.util.Set<String> jobTypes,
            java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses,
            java.time.Instant cutoff,
            java.time.Instant cursorAt,
            Long cursorId,
            int limit,
            Long excludedJobId
    ) {
            throw new AssertionError("Unused async capability: findRetentionCandidates");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findRunningTimedOut");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused async capability: deletePlatformIfVersionMatches");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findWaitingInputTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findWaitingCallbackTimedOut");
        }
}

}
