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
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DataExchangeCapacityTest {

    private static final Long TENANT_ID = 101L;
    private static final Long SOURCE_APP_ID = 2L;
    private static final Long JOB_ID = 9001L;
    private static final Instant NOW = Instant.parse("2026-07-16T08:00:00Z");
    private static final int ROWS = 500_000;

    @Test
    void exportStreamsFiveHundredThousandRowsWithoutMaterializingResultWorkbookInMemory() {
        ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
        ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
        ExchangeDataSourceRepository dataSources = mock(ExchangeDataSourceRepository.class);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        CountingSpreadsheetPort spreadsheets = new CountingSpreadsheetPort();
        ExchangeDataSourceVersion dataSourceVersion = dataSourceVersion();
        ExchangeQueryVersion queryVersion = queryVersion(dataSourceVersion);
        ExchangeTemplateVersion templateVersion = templateVersion(queryVersion);
        when(templates.findVersion(SOURCE_APP_ID, TENANT_ID, templateVersion.versionId()))
                .thenReturn(Optional.of(templateVersion));
        when(queries.findVersion(SOURCE_APP_ID, TENANT_ID, queryVersion.versionId()))
                .thenReturn(Optional.of(queryVersion));
        when(dataSources.findVersionForAcquisition(
                SOURCE_APP_ID,
                dataSourceVersion.dataSourceId(),
                dataSourceVersion.versionId(),
                dataSourceVersion.contentDigest()
        )).thenReturn(Optional.of(dataSourceVersion));
        jobs.insert(exportJob(templateVersion, queryVersion, dataSourceVersion));
        var published = mock(io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService.class);
        var stamp = mock(io.saasforge.dataexchange.application.query.PublishedQueryExecutionStamp.class);
        when(stamp.digest()).thenReturn("f".repeat(64));
        when(published.resolveExecutionStamp(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(stamp);
        org.mockito.Mockito.doAnswer(call -> {
            streamRows(1000, call.getArgument(4));
            return null;
        }).when(published).streamExport(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        DataExchangeExportAsyncJobHandler handler = new DataExchangeExportAsyncJobHandler(
                templates,
                queries,
                dataSources,
                published,
                ignored -> new io.saasforge.security.SecurityContext(
                        new io.saasforge.security.TenantContext(TENANT_ID, "tenant", "INTERNAL", "Tenant", 0L),
                        new io.saasforge.security.AppContext(SOURCE_APP_ID, "app-one", "App One", 0L),
                        new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 7001L, "Admin", "INTERNAL"),
                        java.util.Set.of(), java.util.Set.of(io.saasforge.dataexchange.application.common.ExchangePermissionCodes.JOB_EXPORT), java.util.List.of(), "trace"),
                spreadsheets,
                new ArchivingExchangeFilePort(),
                new ResumableStepExecutor(jobs, new AsyncJobProgressService(
                        jobs,
                        Clock.fixed(NOW, ZoneOffset.UTC)
                )),
                new DataExchangeProperties(),
                new tools.jackson.databind.json.JsonMapper()
        );

        AsyncJobResult result = handler.handle(jobs.findById(TENANT_ID, JOB_ID).orElseThrow());

        assertThat(result.succeeded()).isTrue();
        assertThat(result.resultPayload()).containsEntry("rowCount", (long) ROWS);
        assertThat(spreadsheets.maxBatchRows()).isLessThanOrEqualTo(1_000);
    }

    private static void streamRows(int fetchSize, io.saasforge.dataexchange.application.port.RowBatchConsumer consumer) {
        int emitted = 0;
        while (emitted < ROWS) {
            int batchSize = Math.min(fetchSize, ROWS - emitted);
            List<Map<String, Object>> rows = new ArrayList<>(batchSize);
            for (int index = 0; index < batchSize; index++) {
                int rowNumber = emitted + index + 1;
                rows.add(Map.of(
                        "record_no", "C%06d".formatted(rowNumber),
                        "status", "ACTIVE"
                ));
            }
            consumer.accept(rows);
            emitted += batchSize;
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
                        "parameters", Map.of("status", "ACTIVE")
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

    private static ExchangeQueryVersion queryVersion(ExchangeDataSourceVersion dataSourceVersion) {
        return ExchangeQueryVersion.draft(601L, 701L, 1, ExchangeConfigSource.ONLINE, "select record_no, status from record where tenant_id = :__tenantId", QueryDataScope.TENANT, dataSourceVersion.dataSourceId(), dataSourceVersion.versionId(), dataSourceVersion.contentDigest(), new io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract("test:records", 1, io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode.SQL_GUARD, java.util.Set.of(io.saasforge.security.DataScopeType.ALL), java.util.List.of("public.records"), "a".repeat(64), java.util.Set.of(), "first-phase-v1", null), "{\"type\":\"object\"}", "[{\"name\":\"record_no\",\"type\":\"string\"},{\"name\":\"status\",\"type\":\"string\"}]", ROWS, 30, 7001L, NOW.minusSeconds(30)).submit(7002L, NOW.minusSeconds(25))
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
                ROWS,
                30,
                7001L,
                NOW.minusSeconds(15)
        ).submit(7002L, NOW.minusSeconds(10))
                .approve(8001L, NOW.minusSeconds(5));
    }

    private static final class CountingSpreadsheetPort implements SpreadsheetPort {

        private int maxBatchRows;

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
            long[] count = {0L};
            rows.readBatches(batch -> {
                count[0] += batch.size();
                maxBatchRows = Math.max(maxBatchRows, batch.size());
            });
            try {
                Path path = Files.createTempFile("data-exchange-capacity-", request.format().extension());
                Files.writeString(path, "streamed rows: " + count[0]);
                return new GeneratedSpreadsheet(
                        path,
                        request.filenamePrefix() + request.format().extension(),
                        request.format().contentType(),
                        Files.size(path),
                        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                        count[0]
                );
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        }

        @Override
        public GeneratedSpreadsheet fillTemplate(SpreadsheetFillRequest request, RowBatchSource rows) {
            throw new UnsupportedOperationException();
        }

        @Override
        public GeneratedSpreadsheet stampTemplate(SpreadsheetTemplateStampRequest request) {
            throw new UnsupportedOperationException();
        }

        private int maxBatchRows() {
            return maxBatchRows;
        }

        @Override
        public io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet writeWorkbook(io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWorkbookWriteRequest request) {
            throw new AssertionError("Unused repository capability: writeWorkbook");
        }
}

    private static final class ArchivingExchangeFilePort implements ExchangeFilePort {
        @Override
        public io.saasforge.dataexchange.application.file.OwnedExchangeFile findOwnedTemplateSource(
                io.saasforge.security.SecurityContext original, Long versionId, String fileCode, ExchangeFileRole role) {
            throw new AssertionError("owned source discovery is exercised by dedicated native PostgreSQL tests");
        }


        @Override
        public InternalFileHandle openInternal(
                Long tenantId,
                Long sourceAppId,
                String fileCode,
                String bizType,
                String bizId,
                ExchangeFileRole role
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ArchivedExchangeFile archive(ArchiveExchangeFileCommand command) {
            return new ArchivedExchangeFile(
                    "file_export_001",
                    command.filename(),
                    command.contentType(),
                    command.sizeBytes(),
                    command.checksumSha256(),
                    command.role()
            );
        }

        @Override
        public Optional<ArchivedExchangeFile> findByJobRole(Long tenantId, Long sourceAppId, Long jobId, ExchangeFileRole role) {
            return Optional.empty();
        }

        @Override
        public Optional<ArchivedExchangeFile> findByTemplateVersionRole(
                Long tenantId, Long sourceAppId,
                Long templateVersionId,
                ExchangeFileRole role
        ) {
            return Optional.empty();
        }

        @Override
        public java.util.Optional<io.saasforge.dataexchange.application.file.ArchivedExchangeFile> lockByTemplateVersionRole(
                Long tenantId, Long appId, Long versionId, io.saasforge.dataexchange.application.file.ExchangeFileRole role) {
            return findByTemplateVersionRole(tenantId, appId, versionId, role);
        }

        @Override
        public void deleteJobFiles(Long tenantId, Long sourceAppId, Long jobId, java.util.Set<ExchangeFileRole> roles, String reason) {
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
            return new AsyncJobPage(List.of(), 0, query.pageNo(), query.pageSize());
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
