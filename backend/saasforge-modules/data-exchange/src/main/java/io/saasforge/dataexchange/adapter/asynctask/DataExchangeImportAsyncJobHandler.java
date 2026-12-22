package io.saasforge.dataexchange.adapter.asynctask;

import io.saasforge.common.json.LongValueContract;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.core.AsyncStepResult;
import io.saasforge.asynctask.core.ResumableAsyncStep;
import io.saasforge.asynctask.core.ResumableStepExecutor;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.adapter.file.DataExchangeFileReferences;
import io.saasforge.dataexchange.application.file.ArchiveExchangeFileCommand;
import io.saasforge.dataexchange.application.file.ArchivedExchangeFile;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.file.InternalFileHandle;
import io.saasforge.dataexchange.application.file.RemoteExchangeFileDownloader;
import io.saasforge.dataexchange.application.importing.DataExchangeImportApplicationService;
import io.saasforge.dataexchange.application.importing.ImportBatch;
import io.saasforge.dataexchange.application.importing.ImportBatchApplyResult;
import io.saasforge.dataexchange.application.importing.ImportBatchValidationResult;
import io.saasforge.dataexchange.application.importing.ImportContext;
import io.saasforge.dataexchange.application.importing.ImportError;
import io.saasforge.dataexchange.application.importing.ImportErrorReportWriter;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.importing.ImportProgressTracker;
import io.saasforge.dataexchange.application.importing.ImportRow;
import io.saasforge.dataexchange.application.job.DataExchangeJobException;
import io.saasforge.dataexchange.application.job.ExchangeBusinessOutcome;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ImportHandler;
import io.saasforge.dataexchange.application.port.ImportTransactionRunner;
import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatch;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetError;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetReadRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetRow;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationRequest;
import io.saasforge.dataexchange.application.template.TemplateWorkbookDefinition;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetValidationResult;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class DataExchangeImportAsyncJobHandler implements AsyncJobHandler {

    private static final String STEP_LOAD_CONFIG = "load:config";
    private static final String STEP_VALIDATE_TEMPLATE = "validate:template";
    private static final String STEP_VALIDATE_ROWS = "validate:rows";
    private static final String STEP_AWAIT_CONFIRMATION = "await:confirmation";
    private static final String STEP_APPLY_BATCH_PREFIX = "apply:batch:";
    private static final String ERROR_CONFIGURATION = "EXCHANGE_IMPORT_CONFIGURATION_INVALID";
    private static final String ERROR_EXECUTION_FAILED = "EXCHANGE_IMPORT_EXECUTION_FAILED";

    private final ExchangeTemplateRepository templates;
    private final ImportHandlerRegistry importHandlers;
    private final SpreadsheetPort spreadsheets;
    private final ExchangeFilePort files;
    private final ImportTransactionRunner transactions;
    private final AsyncJobRepository jobs;
    private final ResumableStepExecutor stepExecutor;
    private final AsyncJobProgressService progress;
    private final DataExchangeProperties properties;
    private final ObjectMapper objectMapper;
    private final ImportErrorReportWriter errorReports;

    public DataExchangeImportAsyncJobHandler(
            ExchangeTemplateRepository templates,
            ImportHandlerRegistry importHandlers,
            SpreadsheetPort spreadsheets,
            ExchangeFilePort files,
            ImportTransactionRunner transactions,
            AsyncJobRepository jobs,
            ResumableStepExecutor stepExecutor,
            AsyncJobProgressService progress,
            DataExchangeProperties properties,
            ObjectMapper objectMapper
    ) {
        this.templates = Objects.requireNonNull(templates, "templates must not be null");
        this.importHandlers = Objects.requireNonNull(importHandlers, "importHandlers must not be null");
        this.spreadsheets = Objects.requireNonNull(spreadsheets, "spreadsheets must not be null");
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.jobs = Objects.requireNonNull(jobs, "jobs must not be null");
        this.stepExecutor = Objects.requireNonNull(stepExecutor, "stepExecutor must not be null");
        this.progress = Objects.requireNonNull(progress, "progress must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.errorReports = new ImportErrorReportWriter(spreadsheets);
    }

    @Override
    public String jobType() {
        return DataExchangeImportApplicationService.JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        try {
            AsyncJobResult loadResult = stepExecutor.execute(
                    job,
                    List.of(new ResumableAsyncStep(STEP_LOAD_CONFIG, this::loadConfig))
            );
            if (!loadResult.succeeded()) {
                return loadResult;
            }
            AsyncJob current = reload(job);
            ImportJobDefinition definition = definitionFrom(current);
            ImportProgressTracker tracker = tracker(current);
            ValidationOutcome validation = validate(current, definition, tracker);
            if (!validation.errors().isEmpty() && definition.commitMode() == ImportCommitMode.ATOMIC) {
                return AsyncJobResult.success(validationFailedPayload(definition, validation));
            }
            current = reload(job);
            if (definition.executionMode() == ImportExecutionMode.REQUIRE_CONFIRMATION
                    && !hasSucceededStep(current, STEP_AWAIT_CONFIRMATION)) {
                tracker.waitingConfirmation();
                return AsyncJobResult.waitingForInput(
                        DataExchangeImportApplicationService.WAITING_CONFIRMATION_DESCRIPTION,
                        validationPayload(definition, validation)
                );
            }
            if (definition.executionMode() == ImportExecutionMode.AUTO_EXECUTE
                    && !hasSucceededStep(current, STEP_AWAIT_CONFIRMATION)) {
                progress.updateStepResult(
                        current.tenantId(),
                        current.sourceAppId(),
                        current.jobId(),
                        STEP_AWAIT_CONFIRMATION,
                        AsyncJobStepStatus.SUCCEEDED,
                        Map.of("mode", "AUTO_EXECUTE"),
                        null
                );
            }
            ApplyOutcome apply = apply(reload(job), definition, tracker);
            return AsyncJobResult.success(finalPayload(definition, validation, apply));
        } catch (DataExchangeJobException exception) {
            return exception.retryable()
                    ? AsyncJobResult.failure(exception.errorCode())
                    : AsyncJobResult.permanentFailure(exception.errorCode());
        } catch (RuntimeException exception) {
            return AsyncJobResult.failure(ERROR_EXECUTION_FAILED);
        }
    }

    private AsyncStepResult loadConfig(AsyncJob job) {
        try {
            ImportJobDefinition definition = definitionFrom(job);
            return AsyncStepResult.success(Map.of(
                    "templateVersionId", definition.templateVersionId().toString(),
                    "templateDigest", definition.templateDigest(),
                    "templateFileCode", definition.templateFileCode(),
                    "importHandlerCode", definition.handlerCode(),
                    "importCommitMode", definition.commitMode().name(),
                    "importExecutionMode", definition.executionMode().name()
            ));
        } catch (DataExchangeJobException exception) {
            return exception.retryable()
                    ? AsyncStepResult.failure(exception.errorCode())
                    : AsyncStepResult.permanentFailure(exception.errorCode());
        } catch (RuntimeException exception) {
            return AsyncStepResult.permanentFailure(ERROR_CONFIGURATION);
        }
    }

    private ValidationOutcome validate(
            AsyncJob job,
            ImportJobDefinition definition,
            ImportProgressTracker tracker
    ) {
        Path source = downloadSource(job);
        try {
            List<ImportError> errors = new ArrayList<>();
            SpreadsheetValidationResult workbook = spreadsheets.validate(new SpreadsheetValidationRequest(
                    source,
                    SpreadsheetFormat.XLSX,
                    definition.sheetName(),
                    definition.headers(),
                    definition.headerRowNumber(),
                    definition.maxRows(),
                    definition.maxColumns(),
                    true,
                    definition.templateCode(),
                    definition.templateVersionId(),
                    definition.version().workbookDigest()
            ));
            errors.addAll(importErrors(workbook.errors()));
            progress.updateStepResult(
                    job.tenantId(),
                    job.sourceAppId(),
                    job.jobId(),
                    STEP_VALIDATE_TEMPLATE,
                    errors.isEmpty() ? AsyncJobStepStatus.SUCCEEDED : AsyncJobStepStatus.FAILED,
                    Map.of("errorCount", errors.size()),
                    errors.isEmpty() ? null : "template validation failed"
            );
            AtomicLong rowCount = new AtomicLong();
            if (errors.isEmpty()) {
                ImportHandler handler = importHandlers.requireCompatible(definition.version());
                AtomicInteger batchNumber = new AtomicInteger();
                spreadsheets.readBatches(readRequest(source, definition), batch -> {
                    int currentBatch = batchNumber.incrementAndGet();
                    ImportBatch importBatch = importBatch(batch);
                    ImportBatchValidationResult result = handler.validateBatch(
                            context(job, definition, currentBatch),
                            importBatch
                    );
                    rowCount.addAndGet(importBatch.size());
                    errors.addAll(result.errors());
                    tracker.onRowsProcessed(
                            ImportProgressTracker.Phase.VALIDATION,
                            rowCount.get(),
                            definition.maxRows()
                    );
                });
            }
            Optional<ArchivedExchangeFile> errorReport = archiveErrors(job, errors, tracker);
            Map<String, Object> resultPayload = validationStepPayload(rowCount.get(), errors, errorReport);
            progress.updateStepResult(
                    job.tenantId(),
                    job.sourceAppId(),
                    job.jobId(),
                    STEP_VALIDATE_ROWS,
                    AsyncJobStepStatus.SUCCEEDED,
                    resultPayload,
                    null
            );
            return new ValidationOutcome(rowCount.get(), List.copyOf(errors), errorReport);
        } finally {
            deleteQuietly(source);
        }
    }

    private ApplyOutcome apply(
            AsyncJob job,
            ImportJobDefinition definition,
            ImportProgressTracker tracker
    ) {
        Path source = downloadSource(job);
        try {
            if (definition.commitMode() == ImportCommitMode.ATOMIC) {
                return transactions.atomic(() -> streamApply(job, definition, tracker, source, false));
            }
            return streamApply(job, definition, tracker, source, true);
        } finally {
            deleteQuietly(source);
        }
    }

    private ApplyOutcome streamApply(
            AsyncJob job,
            ImportJobDefinition definition,
            ImportProgressTracker tracker,
            Path source,
            boolean persistBatchSteps
    ) {
        ImportHandler handler = importHandlers.requireCompatible(definition.version());
        ApplyAccumulator accumulator = new ApplyAccumulator();
        AtomicInteger batchNumber = new AtomicInteger();
        spreadsheets.readBatches(readRequest(source, definition), batch -> {
            int currentBatch = batchNumber.incrementAndGet();
            String stepName = batchStepName(currentBatch);
            Optional<AsyncJobStep> existing = step(job, stepName);
            if (persistBatchSteps && existing.isPresent()) {
                accumulator.addSkippedStep(existing.orElseThrow());
                tracker.onRowsProcessed(
                        ImportProgressTracker.Phase.APPLY,
                        accumulator.processedRows(),
                        definition.maxRows()
                );
                return;
            }
            ImportBatch importBatch = importBatch(batch);
            ImportBatchApplyResult result = persistBatchSteps
                    ? transactions.batch(() -> handler.applyBatch(
                            context(job, definition, currentBatch),
                            importBatch
                    ))
                    : handler.applyBatch(context(job, definition, currentBatch), importBatch);
            accumulator.add(result);
            if (!persistBatchSteps && (!result.errors().isEmpty() || result.failed() > 0)) {
                throw new IllegalStateException("atomic import batch failed");
            }
            if (persistBatchSteps) {
                progress.updateStepResult(
                        job.tenantId(),
                        job.sourceAppId(),
                        job.jobId(),
                        stepName,
                        AsyncJobStepStatus.SUCCEEDED,
                        applyStepPayload(result),
                        null
                );
            }
            tracker.onRowsProcessed(
                    ImportProgressTracker.Phase.APPLY,
                    accumulator.processedRows(),
                    definition.maxRows()
            );
        });
        Optional<ArchivedExchangeFile> report = archiveErrors(job, accumulator.errors(), tracker);
        return new ApplyOutcome(
                accumulator.succeeded(),
                accumulator.failed(),
                accumulator.skipped(),
                List.copyOf(accumulator.errors()),
                report
        );
    }

    private Optional<ArchivedExchangeFile> archiveErrors(
            AsyncJob job,
            List<ImportError> errors,
            ImportProgressTracker tracker
    ) {
        Optional<GeneratedSpreadsheet> generated = errorReports.write(
                errors,
                "import-errors-" + job.jobId()
        );
        if (generated.isEmpty()) {
            return Optional.empty();
        }
        tracker.errorReport("archiving import error report");
        GeneratedSpreadsheet file = generated.orElseThrow();
        try {
            return Optional.of(files.archive(new ArchiveExchangeFileCommand(
                    job.sourceAppId(),
                    job.tenantId(),
                    DataExchangeFileReferences.ASYNC_JOB_BIZ_TYPE,
                    job.jobId().toString(),
                    ExchangeFileRole.IMPORT_ERROR_REPORT,
                    file.filename(),
                    file.contentType(),
                    file.sizeBytes(),
                    file.checksumSha256(),
                    file.path(),
                    FileVisibility.INTERNAL,
                    FileSensitivityLevel.RESTRICTED
            )));
        } finally {
            closeQuietly(file);
        }
    }

    private ImportJobDefinition definitionFrom(AsyncJob job) {
        ImportJobPayload payload = ImportJobPayload.from(job);
        ExchangeTemplateVersion version = templates.findVersion(
                        job.sourceAppId(),
                        job.tenantId(),
                        payload.templateVersionId()
                )
                .orElseThrow(() -> DataExchangeJobException.notFound(
                        "template version",
                        payload.templateVersionId()
                ));
        requireAcceptedVersion(version.status());
        requireEquals(payload.templateDigest(), version.contentDigest(), "EXCHANGE_IMPORT_DIGEST_MISMATCH");
        requireEquals(payload.templateFileCode(), version.templateFileCode(), "EXCHANGE_IMPORT_TEMPLATE_FILE_CHANGED");
        requireEquals(payload.handlerCode(), version.importHandlerCode(), "EXCHANGE_IMPORT_HANDLER_CHANGED");
        if (payload.commitMode() != version.importCommitMode()
                || payload.executionMode() != version.importExecutionMode()) {
            throw DataExchangeJobException.permanent(
                    ERROR_CONFIGURATION,
                    "import execution mode changed"
            );
        }
        importHandlers.requireCompatible(version);
        String templateCode = templates.findForManagement(job.sourceAppId(), job.tenantId(), version.templateId())
                .or(() -> templates.findAppShared(job.sourceAppId(), version.templateId()))
                .orElseThrow(() -> DataExchangeJobException.notFound("template", version.templateId()))
                .templateCode();
        TemplateWorkbookDefinition template = parseDefinition(version.definitionJson());
        return new ImportJobDefinition(
                payload.templateVersionId(),
                payload.templateDigest(),
                payload.templateFileCode(),
                payload.handlerCode(),
                payload.commitMode(),
                payload.executionMode(),
                Math.min(payload.maxRows(), properties.getLimits().getMaxImportRows()),
                version,
                templateCode,
                template.sheetName(),
                template.headers(),
                template.headerRowNumber(),
                template.maxColumns()
        );
    }

    private SpreadsheetReadRequest readRequest(Path source, ImportJobDefinition definition) {
        return new SpreadsheetReadRequest(
                source,
                SpreadsheetFormat.XLSX,
                definition.sheetName(),
                definition.headerRowNumber(),
                Math.max(1, properties.getLimits().getFetchSize()),
                definition.maxRows(),
                definition.maxColumns()
        );
    }

    private Path downloadSource(AsyncJob job) {
        ArchivedExchangeFile source = files.findByJobRole(
                        job.tenantId(), job.sourceAppId(),
                        job.jobId(),
                        ExchangeFileRole.IMPORT_SOURCE
                )
                .orElseThrow(() -> DataExchangeJobException.permanent(
                        "EXCHANGE_IMPORT_SOURCE_MISSING",
                        "import source file is missing"
                ));
        try {
            InternalFileHandle handle = files.openInternal(
                    job.tenantId(),
                    job.sourceAppId(),
                    source.fileCode(),
                    DataExchangeFileReferences.ASYNC_JOB_BIZ_TYPE,
                    job.jobId().toString(),
                    ExchangeFileRole.IMPORT_SOURCE
            );
            URI uri = handle.url();
            return RemoteExchangeFileDownloader.download(uri, "saasforge-import-source-", ".xlsx");
        } catch (DataExchangeJobException exception) {
            throw exception;
        } catch (Exception exception) {
            throw DataExchangeJobException.retryable(
                    "EXCHANGE_IMPORT_SOURCE_DOWNLOAD_FAILED",
                    "import source download failed",
                    exception
            );
        }
    }

    private ImportContext context(AsyncJob job, ImportJobDefinition definition, int batchNumber) {
        return new ImportContext(
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                definition.templateVersionId(),
                definition.handlerCode(),
                definition.commitMode(),
                definition.executionMode(),
                Map.of("batchNumber", batchNumber)
        );
    }

    private ImportBatch importBatch(SpreadsheetBatch batch) {
        List<ImportRow> rows = new ArrayList<>(batch.size());
        for (SpreadsheetRow row : batch.rows()) {
            rows.add(new ImportRow(row.rowNumber(), row.cells()));
        }
        return new ImportBatch(rows);
    }

    private TemplateWorkbookDefinition parseDefinition(String definitionJson) {
        try {
            return TemplateWorkbookDefinition.parse(objectMapper, definitionJson);
        } catch (RuntimeException exception) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_IMPORT_TEMPLATE_DEFINITION_INVALID", "template definition is invalid");
        }
    }

    private AsyncJob reload(AsyncJob job) {
        return jobs.findById(job.tenantId(), job.sourceAppId(), job.jobId())
                .orElseThrow(() -> DataExchangeJobException.notFound("import job", job.jobId()));
    }

    private ImportProgressTracker tracker(AsyncJob job) {
        return new ImportProgressTracker(
                progress,
                java.time.Clock.systemUTC(),
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                job.progressPercent()
        );
    }

    private static boolean hasSucceededStep(AsyncJob job, String stepName) {
        return step(job, stepName)
                .map(step -> step.status() == AsyncJobStepStatus.SUCCEEDED)
                .orElse(false);
    }

    private static Optional<AsyncJobStep> step(AsyncJob job, String stepName) {
        return job.steps().stream()
                .filter(candidate -> candidate.stepName().equals(stepName))
                .findFirst();
    }

    private static String batchStepName(int batchNumber) {
        return STEP_APPLY_BATCH_PREFIX + "%06d".formatted(batchNumber);
    }

    private static Map<String, Object> validationStepPayload(
            long rowCount,
            List<ImportError> errors,
            Optional<ArchivedExchangeFile> errorReport
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("rowCount", rowCount);
        payload.put("validRows", Math.max(0L, rowCount - errors.size()));
        payload.put("errorCount", errors.size());
        errorReport.ifPresent(file -> payload.put("errorReportFileCode", file.fileCode()));
        return Map.copyOf(payload);
    }

    private static Map<String, Object> validationPayload(
            ImportJobDefinition definition,
            ValidationOutcome validation
    ) {
        Map<String, Object> payload = new LinkedHashMap<>(validationStepPayload(
                validation.rowCount(),
                validation.errors(),
                validation.errorReport()
        ));
        payload.put("templateVersionId", definition.templateVersionId().toString());
        return Map.copyOf(payload);
    }

    private static Map<String, Object> validationFailedPayload(
            ImportJobDefinition definition,
            ValidationOutcome validation
    ) {
        Map<String, Object> payload = new LinkedHashMap<>(validationPayload(definition, validation));
        payload.put("businessOutcome", ExchangeBusinessOutcome.VALIDATION_FAILED.name());
        return Map.copyOf(payload);
    }

    private static Map<String, Object> finalPayload(
            ImportJobDefinition definition,
            ValidationOutcome validation,
            ApplyOutcome apply
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("templateVersionId", definition.templateVersionId().toString());
        payload.put("validatedRows", validation.rowCount());
        payload.put("succeededRows", apply.succeeded());
        payload.put("failedRows", apply.failed());
        payload.put("skippedRows", apply.skipped());
        payload.put("errorCount", validation.errors().size() + apply.errors().size());
        ExchangeBusinessOutcome outcome = apply.errors().isEmpty() && apply.failed() == 0
                ? ExchangeBusinessOutcome.IMPORTED
                : apply.succeeded() > 0
                        ? ExchangeBusinessOutcome.PARTIAL
                        : ExchangeBusinessOutcome.VALIDATION_FAILED;
        payload.put("businessOutcome", outcome.name());
        apply.errorReport()
                .or(validation::errorReport)
                .ifPresent(file -> payload.put("errorReportFileCode", file.fileCode()));
        return Map.copyOf(payload);
    }

    private static Map<String, Object> applyStepPayload(ImportBatchApplyResult result) {
        return Map.of(
                "succeeded", result.succeeded(),
                "failed", result.failed(),
                "skipped", result.skipped(),
                "errorCount", result.errors().size()
        );
    }

    private static List<ImportError> importErrors(List<SpreadsheetError> errors) {
        List<ImportError> result = new ArrayList<>();
        for (SpreadsheetError error : errors) {
            result.add(new ImportError(
                    error.rowNumber() == null ? 1L : error.rowNumber(),
                    error.column(),
                    error.code(),
                    error.message()
            ));
        }
        return result;
    }

    private static void requireAcceptedVersion(ExchangeVersionStatus status) {
        if (status != ExchangeVersionStatus.PUBLISHED && status != ExchangeVersionStatus.ARCHIVED) {
            throw DataExchangeJobException.permanent(
                    ERROR_CONFIGURATION,
                    "configuration version is not executable"
            );
        }
    }

    private static void requireEquals(String expected, String actual, String errorCode) {
        if (!Objects.equals(expected, actual)) {
            throw DataExchangeJobException.permanent(errorCode, "import configuration changed");
        }
    }

    private static void closeQuietly(GeneratedSpreadsheet generated) {
        try {
            generated.close();
        } catch (Exception ignored) {
            // Best-effort cleanup; callers keep the original result.
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (Exception ignored) {
            // Best-effort cleanup; callers keep the original result.
        }
    }

    private record ImportJobPayload(
            Long templateVersionId,
            String templateDigest,
            String templateFileCode,
            String handlerCode,
            ImportCommitMode commitMode,
            ImportExecutionMode executionMode,
            int maxRows
    ) {

        private static ImportJobPayload from(AsyncJob job) {
            try {
                Map<String, Object> payload = job.payload();
                Long templateVersionId = longValue(payload, "templateVersionId");
                if (job.executionScope() != io.saasforge.security.ExecutionScope.APP
                        || !DataExchangeImportApplicationService.JOB_TYPE.equals(job.jobType())
                        || !DataExchangeImportApplicationService.BIZ_TYPE_TEMPLATE_VERSION.equals(job.bizType())
                        || !templateVersionId.toString().equals(job.bizId())) {
                    throw new IllegalArgumentException("import job business reference does not match its accepted version");
                }
                return new ImportJobPayload(
                        templateVersionId,
                        textValue(payload, "templateDigest"),
                        textValue(payload, "templateFileCode"),
                        textValue(payload, "importHandlerCode"),
                        ImportCommitMode.valueOf(textValue(payload, "importCommitMode")),
                        ImportExecutionMode.valueOf(textValue(payload, "importExecutionMode")),
                        intValue(payload, "maxRows")
                );
            } catch (RuntimeException exception) {
                throw DataExchangeJobException.permanent(
                        ERROR_CONFIGURATION,
                        "import payload is invalid"
                );
            }
        }
    }

    private record ImportJobDefinition(
            Long templateVersionId,
            String templateDigest,
            String templateFileCode,
            String handlerCode,
            ImportCommitMode commitMode,
            ImportExecutionMode executionMode,
            int maxRows,
            ExchangeTemplateVersion version,
            String templateCode,
            String sheetName,
            List<String> headers,
            int headerRowNumber,
            int maxColumns
    ) {

        private ImportJobDefinition {
            headers = List.copyOf(headers);
        }
    }

    private record ValidationOutcome(
            long rowCount,
            List<ImportError> errors,
            Optional<ArchivedExchangeFile> errorReport
    ) {

        private ValidationOutcome {
            errors = List.copyOf(errors);
            errorReport = Objects.requireNonNull(errorReport, "errorReport must not be null");
        }
    }

    private record ApplyOutcome(
            long succeeded,
            long failed,
            long skipped,
            List<ImportError> errors,
            Optional<ArchivedExchangeFile> errorReport
    ) {

        private ApplyOutcome {
            errors = List.copyOf(errors);
            errorReport = Objects.requireNonNull(errorReport, "errorReport must not be null");
        }
    }

    private static final class ApplyAccumulator {

        private long succeeded;
        private long failed;
        private long skipped;
        private final List<ImportError> errors = new ArrayList<>();

        private void add(ImportBatchApplyResult result) {
            succeeded += result.succeeded();
            failed += result.failed();
            skipped += result.skipped();
            errors.addAll(result.errors());
        }

        private void addSkippedStep(AsyncJobStep step) {
            succeeded += longPayload(step, "succeeded");
            failed += longPayload(step, "failed");
            skipped += longPayload(step, "skipped");
        }

        private long processedRows() {
            return succeeded + failed + skipped;
        }

        private long succeeded() {
            return succeeded;
        }

        private long failed() {
            return failed;
        }

        private long skipped() {
            return skipped;
        }

        private List<ImportError> errors() {
            return errors;
        }
    }

    private static Long longValue(Map<String, Object> payload, String key) {
        return LongValueContract.positiveString(payload.get(key), key);
    }

    private static int intValue(Map<String, Object> payload, String key) {
        if (!(payload.get(key) instanceof Integer value) || value <= 0) {
            throw new IllegalArgumentException(key + " must be a positive integer");
        }
        return value;
    }

    private static String textValue(Map<String, Object> payload, String key) {
        if (!(payload.get(key) instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException(key + " must be nonblank text");
        }
        return text;
    }

    private static long longPayload(AsyncJobStep step, String key) {
        try {
            return LongValueContract.nonNegativeNumber(step.resultPayload().get(key), key);
        } catch (IllegalArgumentException exception) {
            throw DataExchangeJobException.permanent(ERROR_CONFIGURATION, "completed import batch counters are invalid");
        }
    }
}
