package io.saasforge.dataexchange.adapter.asynctask;

import io.saasforge.dataexchange.support.AsyncJobSnapshots;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobPage;
import io.saasforge.asynctask.core.AsyncJobPageQuery;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.ResumableStepExecutor;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.application.file.ArchiveExchangeFileCommand;
import io.saasforge.dataexchange.application.file.ArchivedExchangeFile;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.file.InternalFileHandle;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.dataexchange.application.port.SqlQueryExecutor;
import io.saasforge.dataexchange.application.port.SqlQueryRequest;
import io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet;
import io.saasforge.dataexchange.application.spreadsheet.RowBatchSource;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatch;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatchConsumer;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFillRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetReadRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetTemplateStampRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationResult;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWriteRequest;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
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
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DataExchangeExportAsyncJobHandlerTest {

    private static final Long TENANT_ID = 101L;
    private static final Long SOURCE_APP_ID = 2L;
    private static final Long JOB_ID = 9001L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");

    @Test
    void rowLimitFailureNeverArchivesPartialOutput() {
        Fixture f = new Fixture();
        org.mockito.Mockito.doAnswer(call -> {
            ((io.saasforge.dataexchange.application.port.RowBatchConsumer) call.getArgument(4)).accept(result(11).rows());
            return null;
        }).when(f.published).streamExport(any(), any(), any(), any(), any());
        AsyncJobResult result = f.handler().handle(f.job);
        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        verify(f.files, never()).archive(any());
        verify(f.published).streamExport(any(), any(), org.mockito.ArgumentMatchers.eq("f".repeat(64)),
                org.mockito.ArgumentMatchers.argThat(job -> job.jobId().equals(f.job.jobId())
                        && job.attempts() == f.job.attempts()), any());
    }

    @Test
    void authorizationChangesStopExecutionBeforeReadingAnExistingResult() {
        Fixture f = new Fixture();
        when(f.published.resolveExecutionStamp(any(), any())).thenThrow(new IllegalStateException("revoked"));
        AsyncJobResult result = f.handler().handle(f.job);
        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("EXCHANGE_EXPORT_AUTHORIZATION_CHANGED");
        verifyNoInteractions(f.files);
        verify(f.published, never()).streamExport(any(), any(), any(), any(), any());
    }

    @Test
    void currentAuthorizedJobReusesItsArchivedResultAfterReauthorization() {
        Fixture f = new Fixture();
        when(f.files.findByJobRole(TENANT_ID, SOURCE_APP_ID, JOB_ID, ExchangeFileRole.EXPORT_RESULT))
                .thenReturn(Optional.of(existingExportResult()));
        AsyncJobResult result = f.handler().handle(f.job);
        assertThat(result.succeeded()).isTrue();
        assertThat(result.resultPayload()).containsEntry("resultFileCode", "existing-export-file");
        verify(f.published).resolveExecutionStamp(any(), org.mockito.ArgumentMatchers.eq(f.query.versionId()));
        verify(f.published, never()).streamExport(any(), any(), any(), any(), any());
        verifyNoInteractions(f.dataSources);
    }

    @Test
    void changedStampStopsExecution() {
        Fixture f = new Fixture();
        var stamp = mock(io.saasforge.dataexchange.application.query.PublishedQueryExecutionStamp.class);
        when(stamp.digest()).thenReturn("e".repeat(64));
        when(f.published.resolveExecutionStamp(any(), any())).thenReturn(stamp);
        AsyncJobResult result = f.handler().handle(f.job);
        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        verifyNoInteractions(f.files);
    }

    @Test
    void workerRejectsAContextFromAnotherAppBeforePublishedExecution() {
        Fixture f = new Fixture();
        f.context = context(3L);
        AsyncJobResult result = f.handler().handle(f.job);
        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        verifyNoInteractions(f.published, f.files);
    }

    @Test
    void securityRevokedPinnedQueryStopsBeforePublishedExecution() {
        Fixture f = new Fixture();
        when(f.queries.findVersion(SOURCE_APP_ID, TENANT_ID, f.query.versionId()))
                .thenReturn(Optional.of(f.query.securityRevoke(8003L, NOW)));
        AsyncJobResult result = f.handler().handle(f.job);
        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        verifyNoInteractions(f.published, f.files);
    }

    private static io.saasforge.dataexchange.application.query.PublishedQueryResult result(int rows) {
        return new io.saasforge.dataexchange.application.query.PublishedQueryResult(
                List.of(new io.saasforge.dataexchange.application.query.PublishedQueryColumn("record_no", "string", false),
                        new io.saasforge.dataexchange.application.query.PublishedQueryColumn("status", "string", false)),
                java.util.stream.IntStream.range(0, rows)
                        .mapToObj(index -> Map.<String, Object>of("record_no", "R" + index, "status", "ACTIVE")).toList());
    }

    private static io.saasforge.security.SecurityContext context(Long appId) {
        return new io.saasforge.security.SecurityContext(
                new io.saasforge.security.TenantContext(TENANT_ID, "tenant-101", "INTERNAL", "Tenant 101", 1L),
                new io.saasforge.security.AppContext(appId, "app-" + appId, "App " + appId, 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                Set.of(), Set.of(io.saasforge.dataexchange.application.common.ExchangePermissionCodes.JOB_EXPORT),
                List.of(), "trace-test");
    }

    @Test
    void rejectsMismatchedJobBusinessReferenceBeforeResolvingVersionsOrFiles() {
        for (var ref : java.util.List.of(Map.entry("other", "501"), Map.entry("data_exchange_template_version", "502"))) {
            Fixture fixture = new Fixture();
            var job = AsyncJobSnapshots.withBusinessReference(fixture.job, ref.getKey(), ref.getValue());
            var result = fixture.handler().handle(job);
            assertThat(result.succeeded()).isFalse();
            assertThat(result.retryable()).isFalse();
            assertThat(result.errorMessage()).isEqualTo("EXCHANGE_EXPORT_CONFIGURATION_INVALID");
            verifyNoInteractions(fixture.templates, fixture.queries, fixture.dataSources, fixture.published, fixture.files);
        }
    }

    private static final class Fixture {
        final ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        final ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        final ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        final ExchangeFilePort files = mock(ExchangeFilePort.class);
        final io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService published =
                mock(io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService.class);
        final ExchangeDataSourceVersion source = dataSourceVersion();
        final ExchangeQueryVersion query = scopedQueryVersion(source);
        final ExchangeTemplateVersion template = templateVersion(query, 10);
        final AsyncJob job = exportJob(template, query, source);
        io.saasforge.security.SecurityContext context = context(SOURCE_APP_ID);

        Fixture() {
            when(templates.findVersion(SOURCE_APP_ID, TENANT_ID, template.versionId())).thenReturn(Optional.of(template));
            when(queries.findVersion(SOURCE_APP_ID, TENANT_ID, query.versionId())).thenReturn(Optional.of(query));
            when(dataSources.findVersionForAcquisition(SOURCE_APP_ID, source.dataSourceId(), source.versionId(), source.contentDigest()))
                    .thenReturn(Optional.of(source));
            var stamp = mock(io.saasforge.dataexchange.application.query.PublishedQueryExecutionStamp.class);
            when(stamp.digest()).thenReturn("f".repeat(64));
            when(published.resolveExecutionStamp(any(), any())).thenReturn(stamp);
        }

        DataExchangeExportAsyncJobHandler handler() {
            InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
            jobs.insert(job);
            return new DataExchangeExportAsyncJobHandler(templates, queries, dataSources, published,
                    ignored -> context, new RowLimitSpreadsheetPort(), files,
                    new ResumableStepExecutor(jobs, new AsyncJobProgressService(jobs, Clock.fixed(NOW, ZoneOffset.UTC))),
                    new DataExchangeProperties(), new tools.jackson.databind.json.JsonMapper());
        }
    }

    private static AsyncJob exportJob(
            ExchangeTemplateVersion templateVersion,
            ExchangeQueryVersion queryVersion,
            ExchangeDataSourceVersion dataSourceVersion
    ) {
        return AsyncJob.rehydrate(
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID,
                new AsyncJobRequester(PrincipalType.SYS_USER, 7001L),
                "data_exchange_export",
                "data_exchange_template_version",
                templateVersion.versionId().toString(),
                Map.of(
                        "templateVersionId", templateVersion.versionId().toString(),
                        "templateDigest", templateVersion.contentDigest(),
                        "queryVersionId", queryVersion.versionId().toString(),
                        "queryDigest", queryVersion.contentDigest(),
                        "dataSourceVersionId", dataSourceVersion.versionId().toString(),
                        "dataSourceDigest", dataSourceVersion.contentDigest(),
                        "executionStampDigest", "f".repeat(64),
                        "outputFormat", "XLSX",
                        "parameters", Map.of()
                ),
                3,
                null,
                AsyncJobTriggerMode.THREAD,
                0,
                null,
                "trace-test",
                NOW,
                List.of(),
                AsyncJobStatus.RUNNING,
                1,
                0,
                "running",
                Map.of(),
                null,
                NOW,
                NOW,
                null,
                NOW,
                0L
        );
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

    private static ArchivedExchangeFile existingExportResult() {
        return new ArchivedExchangeFile(
                "existing-export-file",
                "records.xlsx",
                SpreadsheetFormat.XLSX.contentType(),
                1024L,
                "b".repeat(64),
                ExchangeFileRole.EXPORT_RESULT
        );
    }

    private static ExchangeQueryVersion queryVersion(ExchangeDataSourceVersion dataSourceVersion) {
        return ExchangeQueryVersion.draft(601L, 701L, 1, ExchangeConfigSource.ONLINE, "select record_no, status from record where tenant_id = :__tenantId", QueryDataScope.TENANT, dataSourceVersion.dataSourceId(), dataSourceVersion.versionId(), dataSourceVersion.contentDigest(), new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), "{\"type\":\"object\"}", "[{\"name\":\"record_no\",\"type\":\"string\"},{\"name\":\"status\",\"type\":\"string\"}]", 500_000, 30, 7001L, NOW.minusSeconds(30)).submit(7002L, NOW.minusSeconds(25))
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

    private static ExchangeTemplateVersion templateVersion(ExchangeQueryVersion queryVersion, int maxRows) {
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
                maxRows,
                30,
                7001L,
                NOW.minusSeconds(15)
        ).submit(7002L, NOW.minusSeconds(10))
                .approve(8001L, NOW.minusSeconds(5));
    }

    private static final class RowLimitSpreadsheetPort implements SpreadsheetPort {

        @Override
        public SpreadsheetValidationResult validate(SpreadsheetValidationRequest request) {
            return SpreadsheetValidationResult.validResult();
        }

        @Override
        public void readBatches(SpreadsheetReadRequest request, SpreadsheetBatchConsumer consumer) {
            throw new UnsupportedOperationException();
        }

        @Override
        public GeneratedSpreadsheet writeDirect(SpreadsheetWriteRequest request, RowBatchSource rows) {
            final int[] count = {0};
            rows.readBatches(batch -> {
                count[0] += batch.size();
                if (count[0] > request.maxRows()) {
                    throw new IllegalStateException("EXCHANGE_SPREADSHEET_ROW_LIMIT_EXCEEDED");
                }
            });
            throw new IllegalStateException("EXCHANGE_SPREADSHEET_ROW_LIMIT_EXCEEDED");
        }

        @Override
        public GeneratedSpreadsheet fillTemplate(SpreadsheetFillRequest request, RowBatchSource rows) {
            throw new UnsupportedOperationException();
        }

        @Override
        public GeneratedSpreadsheet stampTemplate(SpreadsheetTemplateStampRequest request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet writeWorkbook(io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWorkbookWriteRequest request) {
            throw new AssertionError("Unused repository capability: writeWorkbook");
        }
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
