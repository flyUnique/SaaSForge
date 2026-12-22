package io.saasforge.dataexchange.application.export;

import io.saasforge.dataexchange.support.AsyncJobSnapshots;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.job.DataExchangeJobException;
import io.saasforge.dataexchange.application.job.DataExchangeJobView;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ExportAcceptanceRepository;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryDataScopeGuardProfile;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DataExchangeExportApplicationServiceTest {

    private static final Long TENANT_ID = 101L;
    private static final Long APP_ID = 2L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");

    private static io.saasforge.asynctask.port.AsyncJobTrigger controlledThreadTrigger() {
        var trigger = org.mockito.Mockito.mock(io.saasforge.asynctask.port.AsyncJobTrigger.class);
        org.mockito.Mockito.when(trigger.supports(io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD))
                .thenReturn(true);
        return trigger;
    }

    @Test
    void submissionFreezesPublishedVersionIdsAndParameters() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        ExchangeDataSourceVersion dataSourceVersion = dataSourceVersion();
        ExchangeQueryVersion queryVersion = queryVersion(dataSourceVersion);
        ExchangeTemplateVersion templateVersion = templateVersion(queryVersion);
        ExchangeTemplate template = template().publish(templateVersion.versionId(), NOW.minusSeconds(1));
        ExchangeQuery query = query().publish(queryVersion.versionId(), NOW.minusSeconds(1));
        ExchangeDataSource dataSource = dataSource().publish(dataSourceVersion.versionId(), NOW.minusSeconds(1));
        when(templates.findVersion(APP_ID, TENANT_ID, templateVersion.versionId()))
                .thenReturn(Optional.of(templateVersion));
        when(templates.findForManagement(APP_ID, TENANT_ID, template.templateId()))
                .thenReturn(Optional.of(template));
        when(queries.findVersion(APP_ID, TENANT_ID, queryVersion.versionId()))
                .thenReturn(Optional.of(queryVersion));
        when(queries.findForManagement(APP_ID, TENANT_ID, query.queryId()))
                .thenReturn(Optional.of(query));
        when(dataSources.findVersion(APP_ID, TENANT_ID, dataSourceVersion.versionId()))
                .thenReturn(Optional.of(dataSourceVersion));
        when(dataSources.findForManagement(APP_ID, TENANT_ID, dataSource.dataSourceId()))
                .thenReturn(Optional.of(dataSource));
        DataExchangeExportApplicationService service = new DataExchangeExportApplicationService(
                templates,
                queries,
                dataSources,
                new AsyncJobService(jobs, () -> 9001L, Clock.fixed(NOW, ZoneOffset.UTC), controlledThreadTrigger()),
                publishedQueries(), jobs, mock(ExportAcceptanceRepository.class)
        );

        DataExchangeJobView view = service.submit(command(Map.of("status", "ACTIVE")));

        AsyncJob job = jobs.findById(TENANT_ID, view.jobId()).orElseThrow();
        assertThat(job.sourceAppId()).isEqualTo(APP_ID);
        assertThat(job.jobType()).isEqualTo("data_exchange_export");
        assertThat(job.bizType()).isEqualTo("data_exchange_template_version");
        assertThat(job.bizId()).isEqualTo("501");
        assertThat(job.triggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
        assertThat(job.requestedBy().actorType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(job.requestedBy().actorId()).isEqualTo(7001L);
        assertThat(job.payload())
                .containsEntry("templateVersionId", "501")
                .containsEntry("templateDigest", templateVersion.contentDigest())
                .containsEntry("queryVersionId", "601")
                .containsEntry("queryDigest", queryVersion.contentDigest())
                .containsEntry("dataSourceVersionId", "801")
                .containsEntry("dataSourceDigest", dataSourceVersion.contentDigest())
                .containsEntry("outputFormat", "XLSX")
                .containsEntry("parameters", Map.of("status", "ACTIVE"));
    }

    @Test
    void submissionRejectsIdempotencyKeyOwnedByAnotherJobType() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        ExchangeDataSourceVersion dataSourceVersion = dataSourceVersion();
        ExchangeQueryVersion queryVersion = queryVersion(dataSourceVersion);
        ExchangeTemplateVersion templateVersion = templateVersion(queryVersion);
        ExchangeTemplate template = template().publish(templateVersion.versionId(), NOW.minusSeconds(1));
        ExchangeQuery query = query().publish(queryVersion.versionId(), NOW.minusSeconds(1));
        ExchangeDataSource dataSource = dataSource().publish(dataSourceVersion.versionId(), NOW.minusSeconds(1));
        when(templates.findVersion(APP_ID, TENANT_ID, templateVersion.versionId()))
                .thenReturn(Optional.of(templateVersion));
        when(templates.findForManagement(APP_ID, TENANT_ID, template.templateId()))
                .thenReturn(Optional.of(template));
        when(queries.findVersion(APP_ID, TENANT_ID, queryVersion.versionId()))
                .thenReturn(Optional.of(queryVersion));
        when(queries.findForManagement(APP_ID, TENANT_ID, query.queryId()))
                .thenReturn(Optional.of(query));
        when(dataSources.findVersion(APP_ID, TENANT_ID, dataSourceVersion.versionId()))
                .thenReturn(Optional.of(dataSourceVersion));
        when(dataSources.findForManagement(APP_ID, TENANT_ID, dataSource.dataSourceId()))
                .thenReturn(Optional.of(dataSource));
        jobs.insert(existingJob(
                8001L,
                "pdf_generate",
                "pdf_document",
                "contract-1",
                "export:record:active"
        ));
        DataExchangeExportApplicationService service = new DataExchangeExportApplicationService(
                templates,
                queries,
                dataSources,
                new AsyncJobService(jobs, () -> 9001L, Clock.fixed(NOW, ZoneOffset.UTC), controlledThreadTrigger()),
                publishedQueries(), jobs, mock(ExportAcceptanceRepository.class)
        );

        assertThatThrownBy(() -> service.submit(command(Map.of("status", "ACTIVE"))))
                .isInstanceOfSatisfying(
                        DataExchangeJobException.class,
                        exception -> assertThat(exception.errorCode())
                                .isEqualTo("EXCHANGE_JOB_IDEMPOTENCY_CONFLICT")
                );
    }

    @Test
    void contractBoundQueryCapturesCurrentAuthorizationBeforeCreatingJob() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        ExchangeDataSourceVersion dataSourceVersion = dataSourceVersion();
        ExchangeQueryVersion queryVersion = scopedQueryVersion(dataSourceVersion);
        ExchangeTemplateVersion templateVersion = templateVersion(queryVersion);
        ExchangeTemplate template = template().publish(templateVersion.versionId(), NOW.minusSeconds(1));
        ExchangeQuery query = query().publish(queryVersion.versionId(), NOW.minusSeconds(1));
        ExchangeDataSource dataSource = dataSource().publish(dataSourceVersion.versionId(), NOW.minusSeconds(1));
        when(templates.findVersion(APP_ID, TENANT_ID, templateVersion.versionId()))
                .thenReturn(Optional.of(templateVersion));
        when(templates.findForManagement(APP_ID, TENANT_ID, template.templateId()))
                .thenReturn(Optional.of(template));
        when(queries.findVersion(APP_ID, TENANT_ID, queryVersion.versionId()))
                .thenReturn(Optional.of(queryVersion));
        when(queries.findForManagement(APP_ID, TENANT_ID, query.queryId()))
                .thenReturn(Optional.of(query));
        when(dataSources.findVersion(APP_ID, TENANT_ID, dataSourceVersion.versionId()))
                .thenReturn(Optional.of(dataSourceVersion));
        when(dataSources.findForManagement(APP_ID, TENANT_ID, dataSource.dataSourceId()))
                .thenReturn(Optional.of(dataSource));
        DataExchangeExportApplicationService service = new DataExchangeExportApplicationService(
                templates,
                queries,
                dataSources,
                new AsyncJobService(jobs, () -> 9001L, Clock.fixed(NOW, ZoneOffset.UTC), controlledThreadTrigger()),
                publishedQueries(), jobs, mock(ExportAcceptanceRepository.class)
        );

        var view = service.submit(command(Map.of("status", "ACTIVE")));
        assertThat(jobs.findById(TENANT_ID, view.jobId())).isPresent();
        assertThat(jobs.findById(TENANT_ID, view.jobId()).orElseThrow().payload())
                .containsEntry("executionStampDigest", "f".repeat(64));
    }

    private static io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService publishedQueries() {
        var published = mock(io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService.class);
        var stamp = mock(io.saasforge.dataexchange.application.query.PublishedQueryExecutionStamp.class);
        when(stamp.digest()).thenReturn("f".repeat(64));
        when(published.resolveExecutionStamp(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(stamp);
        return published;
    }

    private static SubmitExportCommand command(Map<String, Object> parameters) {
        return new SubmitExportCommand(
                admin(ExchangePermissionCodes.JOB_EXPORT),
                501L,
                "xlsx",
                parameters,
                "export:record:active"
        );
    }

    private static ExchangeTemplate template() {
        return ExchangeTemplate.create(401L, APP_ID, "record-export-template", ExchangeDirection.EXPORT, MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(60));
    }

    private static ExchangeQuery query() {
        return ExchangeQuery.create(701L, APP_ID, "record-export-query", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(60));
    }

    private static ExchangeDataSource dataSource() {
        return ExchangeDataSource.create(701L, APP_ID, "tenant-reporting", MetadataScope.TENANT, TENANT_ID, NOW.minusSeconds(60));
    }

    private static ExchangeDataSourceVersion dataSourceVersion() {
        return ExchangeDataSourceVersion.draft(
                801L,
                701L,
                1,
                ExchangeConfigSource.ONLINE,
                "POSTGRESQL",
                CredentialMode.CONFIG_REF,
                "tenant-reporting-ref",
                "{\"database\":\"reporting\",\"host\":\"db.internal\",\"port\":5432}",
                "{\"tables\":[\"record\"]}",
                TenantIsolationMode.SQL_GUARD,
                7001L,
                NOW.minusSeconds(45)
        ).submit(7002L, NOW.minusSeconds(40))
                .approve(8001L, NOW.minusSeconds(35));
    }

    private static ExchangeQueryVersion queryVersion(ExchangeDataSourceVersion dataSourceVersion) {
        return ExchangeQueryVersion.draft(601L, 701L, 1, ExchangeConfigSource.ONLINE, "select record_no, status from record where tenant_id = :__tenantId and status = :status", QueryDataScope.TENANT, dataSourceVersion.dataSourceId(), dataSourceVersion.versionId(), dataSourceVersion.contentDigest(), new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), "{\"type\":\"object\"}", "[{\"name\":\"record_no\",\"type\":\"string\"},{\"name\":\"status\",\"type\":\"string\"}]", 500_000, 30, 7001L, NOW.minusSeconds(30)).submit(7002L, NOW.minusSeconds(25))
                .approve(8001L, NOW.minusSeconds(20));
    }

    private static ExchangeQueryVersion scopedQueryVersion(
            ExchangeDataSourceVersion dataSourceVersion
    ) {
        QuerySecurityScopeContract contract = new QuerySecurityScopeContract(
                "record:record",
                1,
                QueryScopeEnforcementMode.SQL_GUARD,
                Set.of(DataScopeType.SELF),
                List.of("reporting.record"),
                dataSourceVersion.contentDigest(),
                Set.of(),
                QueryDataScopeGuardProfile.FIRST_PHASE_V1.code()
        );
        return ExchangeQueryVersion.draft(
                601L,
                701L,
                1,
                ExchangeConfigSource.ONLINE,
                "select record_no, status from reporting.record where tenant_id = :__tenantId",
                QueryDataScope.TENANT,
                dataSourceVersion.dataSourceId(),
                dataSourceVersion.versionId(),
                dataSourceVersion.contentDigest(),
                contract,
                "{\"type\":\"object\"}",
                "[{\"name\":\"record_no\",\"type\":\"string\"},{\"name\":\"status\",\"type\":\"string\"}]",
                500_000,
                30,
                7001L,
                NOW.minusSeconds(30)
        ).submit(7002L, NOW.minusSeconds(25))
                .approve(8001L, NOW.minusSeconds(20));
    }

    private static ExchangeTemplateVersion templateVersion(ExchangeQueryVersion queryVersion) {
        return ExchangeTemplateVersion.draft(
                501L,
                401L,
                1,
                ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.DIRECT_WRITE,
                null,
                queryVersion.versionId(),
                null,
                null,
                null,
                "{\"sheetName\":\"Records\",\"headers\":[\"record_no\",\"status\"],\"filenamePrefix\":\"records\"}",
                500_000,
                30,
                7001L,
                NOW.minusSeconds(15)
        ).submit(7002L, NOW.minusSeconds(10))
                .approve(8001L, NOW.minusSeconds(5));
    }

    private static SecurityContext admin(String... permissions) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-101", "INTERNAL", "Tenant 101", 1L),
                new io.saasforge.security.AppContext(APP_ID, "app-2", "App 2", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                Set.of(),
                Set.of(permissions),
                List.<SecurityDataScope>of(),
                "11111111111111111111111111111111"
        );
    }

    private static AsyncJob existingJob(
            Long jobId,
            String jobType,
            String bizType,
            String bizId,
            String idempotencyKey
    ) {
        return AsyncJob.rehydrate(
                TENANT_ID,
                APP_ID,
                jobId,
                new AsyncJobRequester(PrincipalType.SYS_USER, 7001L),
                jobType,
                bizType,
                bizId,
                Map.of(),
                3,
                idempotencyKey,
                AsyncJobTriggerMode.THREAD,
                0,
                null,
                "trace-existing",
                NOW.minusSeconds(300),
                List.of(),
                AsyncJobStatus.PENDING,
                0,
                0,
                "",
                Map.of(),
                null,
                NOW.minusSeconds(300),
                null,
                null,
                NOW.minusSeconds(300),
                0L
        );
    }

    private static final class InMemoryAsyncJobRepository implements AsyncJobRepository {

        private final Map<Long, AsyncJob> jobs = new LinkedHashMap<>();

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
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope scope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return jobs.values().stream()
                    .filter(job -> job.executionScope() == scope)
                    .filter(job -> java.util.Objects.equals(job.tenantId(), tenantId))
                    .filter(job -> java.util.Objects.equals(job.sourceAppId(), sourceAppId))
                    .filter(job -> idempotencyKey != null && idempotencyKey.equals(job.idempotencyKey()))
                    .findFirst();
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
            throw new UnsupportedOperationException();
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
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new AssertionError("Unused async capability: pageByJobTypes");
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
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused async capability: deleteIfVersionMatches");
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
