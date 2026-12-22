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
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.ResumableStepExecutor;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.adapter.file.DataExchangeFileReferences;
import io.saasforge.dataexchange.application.file.ArchiveExchangeFileCommand;
import io.saasforge.dataexchange.application.file.ArchivedExchangeFile;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.file.InternalFileHandle;
import io.saasforge.dataexchange.application.importing.ImportBatch;
import io.saasforge.dataexchange.application.importing.ImportBatchApplyResult;
import io.saasforge.dataexchange.application.importing.ImportBatchValidationResult;
import io.saasforge.dataexchange.application.importing.ImportContext;
import io.saasforge.dataexchange.application.importing.ImportError;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ImportHandler;
import io.saasforge.dataexchange.application.port.ImportTransactionRunner;
import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet;
import io.saasforge.dataexchange.application.spreadsheet.RowBatchSource;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatch;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatchConsumer;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetError;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFillRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetReadRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetRow;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetTemplateStampRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationResult;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWriteRequest;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class DataExchangeImportAsyncJobHandlerTest {

    private static final Long TENANT_ID = 101L;
    private static final Long SOURCE_APP_ID = 2L;
    private static final Long JOB_ID = 9001L;
    private static final Long TEMPLATE_ID = 401L;
    private static final Long TEMPLATE_VERSION_ID = 501L;
    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("invalidCurrentPayloads")
    void rejectsMalformedCurrentPayloadBeforeApplyingBusinessRows(Map<String, Object> overrides) {
        BusinessStore store = new BusinessStore();
        RecordingImportHandler importHandler = new RecordingImportHandler(store, 0);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        AsyncJob job = importJob(ImportCommitMode.ATOMIC, ImportExecutionMode.AUTO_EXECUTE, List.of(), SOURCE_APP_ID, overrides);
        jobs.insert(job);
        var result = fixture(jobs, importHandler, store, ImportCommitMode.ATOMIC).handle(job);
        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("EXCHANGE_IMPORT_CONFIGURATION_INVALID");
        assertThat(store.rows()).isEmpty();
        assertThat(importHandler.appliedBatchNumbers()).isEmpty();
    }

    private static java.util.stream.Stream<Map<String, Object>> invalidCurrentPayloads() {
        return java.util.stream.Stream.of(
                Map.of("templateVersionId", 501L), Map.of("templateVersionId", 501.9d),
                Map.of("templateVersionId", "0501"), Map.of("templateVersionId", "+501"),
                Map.of("maxRows", "1000"), Map.of("maxRows", 1000L), Map.of("maxRows", 1000.9d),
                Map.of("maxRows", 4294968296L), Map.of("maxRows", 0), Map.of("maxRows", -1),
                Map.of("importHandlerCode", new Object() { @Override public String toString() { return "record-import"; } }),
                Map.of("templateFileCode", new Object() { @Override public String toString() { return "sealed-template-file"; } }));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("invalidResumeCounters")
    void rejectsMalformedCompletedBatchCountersBeforeApplyingMoreRows(Map<String, Object> counters) {
        BusinessStore store = new BusinessStore();
        store.addRows(1L, 2L);
        RecordingImportHandler importHandler = new RecordingImportHandler(store, 0);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        AsyncJob job = importJob(ImportCommitMode.PARTIAL, ImportExecutionMode.AUTO_EXECUTE,
                List.of(AsyncJobStep.succeeded("apply:batch:000001", counters)));
        jobs.insert(job);
        var result = fixture(jobs, importHandler, store, ImportCommitMode.PARTIAL).handle(job);
        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("EXCHANGE_IMPORT_CONFIGURATION_INVALID");
        assertThat(store.rows()).containsExactly(1L, 2L);
        assertThat(importHandler.appliedBatchNumbers()).isEmpty();
    }

    private static java.util.stream.Stream<Map<String, Object>> invalidResumeCounters() {
        return java.util.stream.Stream.of(
                Map.of("succeeded", 2),
                Map.of("succeeded", "2", "failed", 0, "skipped", 0),
                Map.of("succeeded", 2.9d, "failed", 0, "skipped", 0),
                Map.of("succeeded", -2L, "failed", 0, "skipped", 0),
                Map.of("succeeded", new java.math.BigInteger("18446744073709551618"), "failed", 0, "skipped", 0));
    }

    @Test
    void rejectsMismatchedJobBusinessReferenceBeforeApplyingRows() {
        for (var ref : java.util.List.of(Map.entry("other", "501"), Map.entry("data_exchange_template_version", "502"))) {
            BusinessStore store = new BusinessStore();
            RecordingImportHandler importHandler = new RecordingImportHandler(store, 0);
            InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
            AsyncJob job = AsyncJobSnapshots.withBusinessReference(
                    importJob(ImportCommitMode.ATOMIC, ImportExecutionMode.AUTO_EXECUTE, List.of()), ref.getKey(), ref.getValue());
            jobs.insert(job);
            var result = fixture(jobs, importHandler, store, ImportCommitMode.ATOMIC).handle(job);
            assertThat(result.succeeded()).isFalse();
            assertThat(result.retryable()).isFalse();
            assertThat(result.errorMessage()).isEqualTo("EXCHANGE_IMPORT_CONFIGURATION_INVALID");
            assertThat(store.rows()).isEmpty();
            assertThat(importHandler.appliedBatchNumbers()).isEmpty();
        }
    }

    @Test
    void atomicFailureRollsBackAllBatchesAndCreatesNoSucceededBatchStep() {
        BusinessStore store = new BusinessStore();
        RecordingImportHandler importHandler = new RecordingImportHandler(store, 3);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        AsyncJob job = importJob(ImportCommitMode.ATOMIC, ImportExecutionMode.AUTO_EXECUTE, List.of());
        jobs.insert(job);

        AsyncJobResult result = fixture(jobs, importHandler, store, ImportCommitMode.ATOMIC).handle(job);

        assertThat(result.succeeded()).isFalse();
        assertThat(store.rows()).isEmpty();
        assertThat(jobs.findById(TENANT_ID, JOB_ID).orElseThrow().steps())
                .noneMatch(step -> step.stepName().startsWith("apply:batch:"));
    }

    @Test
    void partialRetrySkipsCommittedBatchesAndHandlerIdempotencyClosesCommitStepGap() {
        BusinessStore store = new BusinessStore();
        store.addRows(1L, 2L);
        RecordingImportHandler importHandler = new RecordingImportHandler(store, 0);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        AsyncJob job = importJob(
                ImportCommitMode.PARTIAL,
                ImportExecutionMode.AUTO_EXECUTE,
                List.of(AsyncJobStep.succeeded("apply:batch:000001", Map.of("succeeded", 2L, "failed", 0L, "skipped", 0L)))
        );
        jobs.insert(job);

        AsyncJobResult result = fixture(jobs, importHandler, store, ImportCommitMode.PARTIAL).handle(job);

        assertThat(result.succeeded()).isTrue();
        assertThat(store.rows()).containsExactly(1L, 2L, 3L, 4L, 5L, 6L);
        assertThat(importHandler.appliedBatchNumbers()).containsExactly(2, 3);
    }

    @Test
    void reloadsImportJobWithSourceAppScope() {
        BusinessStore store = new BusinessStore();
        RecordingImportHandler importHandler = new RecordingImportHandler(store, 0);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository(true);
        AsyncJob job = importJob(ImportCommitMode.ATOMIC, ImportExecutionMode.AUTO_EXECUTE, List.of());
        jobs.insert(job);

        AsyncJobResult result = fixture(jobs, importHandler, store, ImportCommitMode.ATOMIC).handle(job);

        assertThat(result.succeeded()).isTrue();
        assertThat(jobs.findById(TENANT_ID, SOURCE_APP_ID, JOB_ID)).get()
                .satisfies(reloaded -> assertThat(reloaded.sourceAppId()).isEqualTo(SOURCE_APP_ID));
    }

    @Test
    void consumesTheSealedWorkbookContractIncludingHeaderPositionAndStableStamp() {
        BusinessStore store = new BusinessStore();
        RecordingImportHandler importHandler = new RecordingImportHandler(store, 0);
        InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
        AsyncJob job = importJob(ImportCommitMode.ATOMIC, ImportExecutionMode.AUTO_EXECUTE, List.of());
        jobs.insert(job);
        StubSpreadsheetPort spreadsheets = new StubSpreadsheetPort();

        AsyncJobResult result = fixture(jobs, importHandler, store, ImportCommitMode.ATOMIC, spreadsheets).handle(job);

        assertThat(result.succeeded()).isTrue();
        assertThat(spreadsheets.validationRequests).singleElement().satisfies(request -> {
            assertThat(request.headerRowNumber()).isEqualTo(2);
            assertThat(request.maxColumns()).isEqualTo(10);
            assertThat(request.expectedTemplateCode()).isEqualTo("records");
            assertThat(request.expectedContentDigest()).isEqualTo(templateVersion(ImportCommitMode.ATOMIC).workbookDigest());
        });
        assertThat(spreadsheets.readRequests).allSatisfy(request -> {
            assertThat(request.headerRowNumber()).isEqualTo(2);
            assertThat(request.maxColumns()).isEqualTo(10);
        }).isNotEmpty();
    }

    @Test
    void carriesEachTrustedSourceAppIntoBothHandlerValidationAndApply() {
        for (Long appId : List.of(2L, 3L)) {
            BusinessStore store = new BusinessStore();
            RecordingImportHandler importHandler = new RecordingImportHandler(store, 0);
            InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository(true);
            AsyncJob job = importJob(ImportCommitMode.ATOMIC, ImportExecutionMode.AUTO_EXECUTE, List.of(), appId);
            jobs.insert(job);

            AsyncJobResult result = fixture(jobs, importHandler, store, ImportCommitMode.ATOMIC,
                    new StubSpreadsheetPort(), appId).handle(job);

            assertThat(result.succeeded()).isTrue();
            assertThat(importHandler.validationContexts).hasSize(3).allSatisfy(context -> {
                assertThat(context.sourceAppId()).isEqualTo(appId);
                assertThat(context.tenantId()).isEqualTo(TENANT_ID);
                assertThat(context.jobId()).isEqualTo(JOB_ID);
            });
            assertThat(importHandler.applyContexts).hasSize(3).allSatisfy(context ->
                    assertThat(context.sourceAppId()).isEqualTo(appId));
        }
    }

    private static DataExchangeImportAsyncJobHandler fixture(
            InMemoryAsyncJobRepository jobs,
            RecordingImportHandler importHandler,
            BusinessStore store,
            ImportCommitMode commitMode
    ) {
        return fixture(jobs, importHandler, store, commitMode, new StubSpreadsheetPort());
    }

    private static DataExchangeImportAsyncJobHandler fixture(
            InMemoryAsyncJobRepository jobs,
            RecordingImportHandler importHandler,
            BusinessStore store,
            ImportCommitMode commitMode,
            SpreadsheetPort spreadsheets
    ) {
        return fixture(jobs, importHandler, store, commitMode, spreadsheets, SOURCE_APP_ID);
    }

    private static DataExchangeImportAsyncJobHandler fixture(
            InMemoryAsyncJobRepository jobs,
            RecordingImportHandler importHandler,
            BusinessStore store,
            ImportCommitMode commitMode,
            SpreadsheetPort spreadsheets,
            Long sourceAppId
    ) {
        ExchangeTemplateRepository templates = org.mockito.Mockito.mock(ExchangeTemplateRepository.class);
        ExchangeTemplateVersion version = templateVersion(commitMode);
        org.mockito.Mockito.when(templates.findVersion(sourceAppId, TENANT_ID, TEMPLATE_VERSION_ID))
                .thenReturn(Optional.of(version));
        org.mockito.Mockito.when(templates.findForManagement(sourceAppId, TENANT_ID, TEMPLATE_ID))
                .thenReturn(Optional.of(io.saasforge.dataexchange.domain.template.ExchangeTemplate.create(
                        TEMPLATE_ID, sourceAppId, "records", io.saasforge.dataexchange.domain.template.ExchangeDirection.IMPORT,
                        io.saasforge.metadata.MetadataScope.TENANT, TENANT_ID, NOW)));
        AsyncJobProgressService progress = new AsyncJobProgressService(
                jobs,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        return new DataExchangeImportAsyncJobHandler(
                templates,
                new ImportHandlerRegistry(List.of(importHandler)),
                spreadsheets,
                new StubExchangeFilePort(),
                new StoreBackedTransactionRunner(store),
                jobs,
                new ResumableStepExecutor(jobs, progress),
                progress,
                new DataExchangeProperties(),
                new tools.jackson.databind.json.JsonMapper()
        );
    }

    private static AsyncJob importJob(
            ImportCommitMode commitMode,
            ImportExecutionMode executionMode,
            List<AsyncJobStep> steps
    ) {
        return importJob(commitMode, executionMode, steps, SOURCE_APP_ID);
    }

    private static AsyncJob importJob(
            ImportCommitMode commitMode,
            ImportExecutionMode executionMode,
            List<AsyncJobStep> steps,
            Long sourceAppId
    ) {
        return importJob(commitMode, executionMode, steps, sourceAppId, Map.of());
    }

    private static AsyncJob importJob(ImportCommitMode commitMode, ImportExecutionMode executionMode,
            List<AsyncJobStep> steps, Long sourceAppId, Map<String, Object> overrides) {
        ExchangeTemplateVersion version = templateVersion(commitMode);
        Map<String, Object> payload = new LinkedHashMap<>(Map.of(
                "templateVersionId", TEMPLATE_VERSION_ID.toString(), "templateDigest", version.contentDigest(),
                "templateFileCode", "sealed-template-file", "importHandlerCode", "record-import",
                "importCommitMode", commitMode.name(), "importExecutionMode", executionMode.name(),
                "maxRows", 1000, "timeoutSeconds", 30));
        payload.putAll(overrides);
        List<AsyncJobStep> allSteps = new ArrayList<>();
        allSteps.add(AsyncJobStep.succeeded("await:confirmation", Map.of("mode", "AUTO_EXECUTE")));
        allSteps.addAll(steps);
        return AsyncJob.rehydrate(
                TENANT_ID,
                sourceAppId,
                JOB_ID,
                new AsyncJobRequester(PrincipalType.SYS_USER, 7001L),
                "data_exchange_import",
                "data_exchange_template_version",
                TEMPLATE_VERSION_ID.toString(),
                payload,
                3,
                null,
                AsyncJobTriggerMode.THREAD,
                0,
                null,
                "trace-test",
                NOW,
                allSteps,
                AsyncJobStatus.RUNNING,
                1,
                40,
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

    private static ExchangeTemplateVersion templateVersion(ImportCommitMode commitMode) {
        return ExchangeTemplateVersion.draft(
                        TEMPLATE_VERSION_ID,
                        TEMPLATE_ID,
                        1,
                        ExchangeConfigSource.ONLINE,
                        ExchangeProcessingMode.STRICT_TEMPLATE,
                        "sealed-template-file",
                        null,
                        "record-import",
                        commitMode,
                        ImportExecutionMode.AUTO_EXECUTE,
                        "{\"sheetName\":\"Records\",\"headers\":[\"record_no\",\"status\"],\"headerRowNumber\":2,\"maxColumns\":10}",
                        1000,
                        30,
                        7001L,
                        NOW.minusSeconds(30)
                )
                .submit(7002L, NOW.minusSeconds(20))
                .approve(8001L, NOW.minusSeconds(10));
    }

    private static final class RecordingImportHandler implements ImportHandler {

        private final BusinessStore store;
        private final int failingBatchNumber;
        private final List<Integer> appliedBatchNumbers = new ArrayList<>();
        private final List<ImportContext> validationContexts = new ArrayList<>();
        private final List<ImportContext> applyContexts = new ArrayList<>();

        private RecordingImportHandler(BusinessStore store, int failingBatchNumber) {
            this.store = store;
            this.failingBatchNumber = failingBatchNumber;
        }

        @Override public String contractVersion() { return "fixture-v1"; }

        @Override
        public String handlerCode() {
            return "record-import";
        }

        @Override
        public Set<ImportCommitMode> supportedCommitModes() {
            return Set.of(ImportCommitMode.ATOMIC, ImportCommitMode.PARTIAL);
        }

        @Override
        public ImportBatchValidationResult validateBatch(ImportContext context, ImportBatch batch) {
            validationContexts.add(context);
            return ImportBatchValidationResult.valid();
        }

        @Override
        public ImportBatchApplyResult applyBatch(ImportContext context, ImportBatch batch) {
            applyContexts.add(context);
            int batchNumber = (int) context.attributes().get("batchNumber");
            appliedBatchNumbers.add(batchNumber);
            store.addRows(batch.rows().stream().map(ImportBatchTestSupport::sourceRowNo).toList());
            if (batchNumber == failingBatchNumber) {
                throw new IllegalStateException("business write failed");
            }
            return ImportBatchApplyResult.applied(batch.size());
        }

        private List<Integer> appliedBatchNumbers() {
            return appliedBatchNumbers;
        }
    }

    private static final class StubSpreadsheetPort implements SpreadsheetPort {
        private final List<SpreadsheetValidationRequest> validationRequests = new ArrayList<>();
        private final List<SpreadsheetReadRequest> readRequests = new ArrayList<>();

        @Override
        public SpreadsheetValidationResult validate(SpreadsheetValidationRequest request) {
            validationRequests.add(request);
            return SpreadsheetValidationResult.validResult();
        }

        @Override
        public void readBatches(SpreadsheetReadRequest request, SpreadsheetBatchConsumer consumer) {
            readRequests.add(request);
            consumer.accept(batch(1L, 2L));
            consumer.accept(batch(3L, 4L));
            consumer.accept(batch(5L, 6L));
        }

        @Override
        public GeneratedSpreadsheet writeDirect(SpreadsheetWriteRequest request, RowBatchSource rows) {
            try {
                Path path = Files.createTempFile("import-errors-", request.format().extension());
                Files.writeString(path, "rowNumber,columnName,errorCode,message\n");
                return new GeneratedSpreadsheet(
                        path,
                        "import-errors" + request.format().extension(),
                        request.format().contentType(),
                        Files.size(path),
                        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                        0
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

        private static SpreadsheetBatch batch(Long... rowNumbers) {
            List<SpreadsheetRow> rows = new ArrayList<>();
            for (Long rowNumber : rowNumbers) {
                rows.add(new SpreadsheetRow(rowNumber, Map.of(
                        "record_no", "C%03d".formatted(rowNumber),
                        "status", "ACTIVE"
                )));
            }
            return new SpreadsheetBatch(rows);
        }

        @Override
        public io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet writeWorkbook(io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWorkbookWriteRequest request) {
            throw new AssertionError("Unused repository capability: writeWorkbook");
        }
}

    private static final class StubExchangeFilePort implements ExchangeFilePort {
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
            try {
                Path source = Files.createTempFile("import-source-", ".xlsx");
                Files.writeString(source, "stub");
                return new InternalFileHandle(
                        source.toUri(),
                        "records.xlsx",
                        SpreadsheetFormat.XLSX.contentType(),
                        NOW.plusSeconds(60)
                );
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        }

        @Override
        public ArchivedExchangeFile archive(ArchiveExchangeFileCommand command) {
            return new ArchivedExchangeFile(
                    "error-report-file",
                    command.filename(),
                    command.contentType(),
                    command.sizeBytes(),
                    command.checksumSha256(),
                    command.role()
            );
        }

        @Override
        public Optional<ArchivedExchangeFile> findByJobRole(Long tenantId, Long sourceAppId, Long jobId, ExchangeFileRole role) {
            if (role == ExchangeFileRole.IMPORT_SOURCE) {
                return Optional.of(new ArchivedExchangeFile(
                        "source-file",
                        "records.xlsx",
                        SpreadsheetFormat.XLSX.contentType(),
                        1024L,
                        "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                        role
                ));
            }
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
        public void deleteJobFiles(Long tenantId, Long sourceAppId, Long jobId, Set<ExchangeFileRole> roles, String reason) {
        }
    }

    private static final class StoreBackedTransactionRunner implements ImportTransactionRunner {

        private final BusinessStore store;

        private StoreBackedTransactionRunner(BusinessStore store) {
            this.store = store;
        }

        @Override
        public <T> T atomic(Supplier<T> work) {
            List<Long> snapshot = store.rows();
            try {
                return work.get();
            } catch (RuntimeException | Error exception) {
                store.replaceRows(snapshot);
                throw exception;
            }
        }

        @Override
        public <T> T batch(Supplier<T> work) {
            return work.get();
        }
    }

    private static final class BusinessStore {

        private final LinkedHashSet<Long> rows = new LinkedHashSet<>();

        private void addRows(List<Long> values) {
            rows.addAll(values);
        }

        private void addRows(Long... values) {
            rows.addAll(List.of(values));
        }

        private List<Long> rows() {
            return new ArrayList<>(rows);
        }

        private void replaceRows(List<Long> values) {
            rows.clear();
            rows.addAll(values);
        }
    }

    private static final class ImportBatchTestSupport {

        private static Long sourceRowNo(io.saasforge.dataexchange.application.importing.ImportRow row) {
            return row.rowNumber();
        }
    }

    private static final class InMemoryAsyncJobRepository implements AsyncJobRepository {

        private final Map<Long, AsyncJob> jobs = new LinkedHashMap<>();
        private final boolean disableTenantOnlyLookup;

        private InMemoryAsyncJobRepository() {
            this(false);
        }

        private InMemoryAsyncJobRepository(boolean disableTenantOnlyLookup) {
            this.disableTenantOnlyLookup = disableTenantOnlyLookup;
        }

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
            if (disableTenantOnlyLookup) {
                return Optional.empty();
            }
            return findById(jobId).filter(job -> job.tenantId().equals(tenantId));
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long sourceAppId, Long jobId) {
            return findById(jobId)
                    .filter(job -> job.tenantId().equals(tenantId))
                    .filter(job -> job.sourceAppId().equals(sourceAppId));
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
