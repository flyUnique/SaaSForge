package io.saasforge.dataexchange.adapter.asynctask;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncStepResult;
import io.saasforge.asynctask.core.ResumableAsyncStep;
import io.saasforge.asynctask.core.ResumableStepExecutor;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.dataexchange.adapter.file.DataExchangeFileReferences;
import io.saasforge.dataexchange.adapter.sql.jdbc.ExportRowLimitExceededException;
import io.saasforge.dataexchange.application.port.SqlQueryExecutionException;
import io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService;
import io.saasforge.dataexchange.application.export.ExportFileAttempt;
import io.saasforge.dataexchange.application.export.ExportJobPayload;
import io.saasforge.dataexchange.application.file.ArchiveExchangeFileCommand;
import io.saasforge.dataexchange.application.file.ArchivedExchangeFile;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.file.InternalFileHandle;
import io.saasforge.dataexchange.application.file.RemoteExchangeFileDownloader;
import io.saasforge.dataexchange.application.job.DataExchangeJobException;
import io.saasforge.dataexchange.application.job.ExchangeBusinessOutcome;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.SpreadsheetPort;
import io.saasforge.dataexchange.application.port.ExportExecutionContextResolver;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.application.query.PublishedQueryExportRequest;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.spreadsheet.GeneratedSpreadsheet;
import io.saasforge.dataexchange.application.spreadsheet.RowBatchSource;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetBatch;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetRow;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetWriteRequest;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFillRequest;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class DataExchangeExportAsyncJobHandler implements AsyncJobHandler {

    private static final String STEP_LOAD_CONFIG = "load:config";
    private static final String STEP_GENERATE_RESULT = "generate:result";
    private static final String ERROR_ROW_LIMIT = "EXCHANGE_EXPORT_ROW_LIMIT_EXCEEDED";
    private static final String ERROR_CONFIGURATION = "EXCHANGE_EXPORT_CONFIGURATION_INVALID";
    private static final String ERROR_EXECUTION_FAILED = "EXCHANGE_EXPORT_EXECUTION_FAILED";

    private final ExchangeTemplateRepository templates;
    private final ExchangeQueryRepository queries;
    private final ExchangeDataSourceRepository dataSources;
    private final PublishedExchangeQueryReadService publishedQueries;
    private final ExportExecutionContextResolver executionContexts;
    private final SpreadsheetPort spreadsheets;
    private final ExchangeFilePort files;
    private final ResumableStepExecutor stepExecutor;
    private final DataExchangeProperties properties;
    private final ObjectMapper objectMapper;

    public DataExchangeExportAsyncJobHandler(
            ExchangeTemplateRepository templates,
            ExchangeQueryRepository queries,
            ExchangeDataSourceRepository dataSources,
            PublishedExchangeQueryReadService publishedQueries,
            ExportExecutionContextResolver executionContexts,
            SpreadsheetPort spreadsheets,
            ExchangeFilePort files,
            ResumableStepExecutor stepExecutor,
            DataExchangeProperties properties,
            ObjectMapper objectMapper
    ) {
        this.templates = Objects.requireNonNull(templates, "templates must not be null");
        this.queries = Objects.requireNonNull(queries, "queries must not be null");
        this.dataSources = Objects.requireNonNull(dataSources, "dataSources must not be null");
        this.publishedQueries = Objects.requireNonNull(publishedQueries, "publishedQueries");
        this.executionContexts = Objects.requireNonNull(executionContexts, "executionContexts");
        this.spreadsheets = Objects.requireNonNull(spreadsheets, "spreadsheets must not be null");
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.stepExecutor = Objects.requireNonNull(stepExecutor, "stepExecutor must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public String jobType() {
        return DataExchangeExportApplicationService.JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        try {
            ExportJobPayload payload = ExportJobPayload.fromPayload(job.payload());
            if (job.executionScope() != io.saasforge.security.ExecutionScope.APP
                    || !DataExchangeExportApplicationService.JOB_TYPE.equals(job.jobType())
                    || !DataExchangeExportApplicationService.BIZ_TYPE_TEMPLATE_VERSION.equals(job.bizType())
                    || !payload.templateVersionId().toString().equals(job.bizId())) {
                throw new IllegalArgumentException("export job business reference does not match its accepted version");
            }
        } catch (RuntimeException exception) {
            return AsyncJobResult.permanentFailure(ERROR_CONFIGURATION);
        }
        return stepExecutor.execute(job, List.of(
                new ResumableAsyncStep(STEP_LOAD_CONFIG, this::loadConfig),
                new ResumableAsyncStep(STEP_GENERATE_RESULT, current -> generateResult(job, current))
        ));
    }

    private AsyncStepResult loadConfig(AsyncJob job) {
        try {
            ExportJobPayload payload = ExportJobPayload.fromPayload(job.payload());
            return AsyncStepResult.success(Map.of(
                    "templateVersionId", payload.templateVersionId().toString(),
                    "templateDigest", payload.templateDigest(),
                    "queryVersionId", payload.queryVersionId().toString(),
                    "queryDigest", payload.queryDigest(),
                    "dataSourceVersionId", payload.dataSourceVersionId().toString(),
                    "dataSourceDigest", payload.dataSourceDigest()
            ));
        } catch (RuntimeException exception) {
            return permanent(ERROR_CONFIGURATION);
        }
    }

    private AsyncStepResult generateResult(AsyncJob claimed, AsyncJob job) {
        try {
            var attempt = ExportFileAttempt.from(claimed);
            if (!attempt.matches(job)) return permanent(ERROR_CONFIGURATION);
            ExportJobPayload payload = attempt.payload();
            ExchangeQueryVersion queryVersion = requireQueryVersion(job, payload);
            SecurityContext context = executionContexts.resolve(job);
            if (!job.sourceAppId().equals(context.appId()) || !job.tenantId().equals(context.tenantId())
                    || context.actor().actorType() != PrincipalType.SYS_USER
                    || job.requestedBy() == null || job.requestedBy().actorType() != PrincipalType.SYS_USER
                    || !job.requestedBy().actorId().equals(context.actor().actorId())
                    || !context.hasPermission(ExchangePermissionCodes.JOB_EXPORT)) {
                throw DataExchangeJobException.forbidden(ExchangePermissionCodes.JOB_EXPORT);
            }
            try {
                var currentStamp = publishedQueries.resolveExecutionStamp(context, queryVersion.versionId());
                if (!currentStamp.digest().equals(payload.executionStampDigest())) throw new IllegalStateException("stamp changed");
            } catch (IllegalStateException exception) {
                throw DataExchangeJobException.permanent("EXCHANGE_EXPORT_AUTHORIZATION_CHANGED", "export authorization changed");
            }
            Optional<ArchivedExchangeFile> existing = files.findByJobRole(
                    job.tenantId(), job.sourceAppId(),
                    job.jobId(),
                    ExchangeFileRole.EXPORT_RESULT
            );
            if (existing.isPresent()) {
                return AsyncStepResult.success(resultPayload(existing.get(), payload.templateVersionId(), 0L));
            }

            ExchangeTemplateVersion templateVersion = requireTemplateVersion(job, payload);
            ExchangeDataSourceVersion dataSourceVersion = requireDataSourceVersion(job, payload, queryVersion);
            checkDataSourceGrant(job, queryVersion);
            Map<String, Object> parameters = payload.parameters();
            TemplateWriteDefinition definition = parseDefinition(templateVersion.definitionJson());
            int maxRows = maxRows(templateVersion, queryVersion);
            PublishedQueryExportRequest request = new PublishedQueryExportRequest(
                    queryVersion.versionId(), parameters, maxRows,
                    (int) timeout(templateVersion, queryVersion).toSeconds());
            RowBatchSource rows = rowsFromQuery(claimed, context, request, payload.executionStampDigest(), definition.headers());
            GeneratedSpreadsheet generated = generateSpreadsheet(
                    attempt,
                    templateVersion,
                    definition,
                    maxRows,
                    rows
            );
            try {
                ArchivedExchangeFile archived = files.archive(new ArchiveExchangeFileCommand(
                        job.sourceAppId(),
                        job.tenantId(),
                        DataExchangeFileReferences.ASYNC_JOB_BIZ_TYPE,
                        job.jobId().toString(),
                        ExchangeFileRole.EXPORT_RESULT,
                        generated.filename(),
                        generated.contentType(),
                        generated.sizeBytes(),
                        generated.checksumSha256(),
                        generated.path(),
                        FileVisibility.INTERNAL,
                        FileSensitivityLevel.INTERNAL,
                        attempt
                ));
                return AsyncStepResult.success(
                        resultPayload(archived, payload.templateVersionId(), generated.rowCount())
                );
            } finally {
                closeQuietly(generated);
            }
        } catch (DataExchangeJobException exception) {
            return exception.retryable() ? retryable(exception.errorCode()) : permanent(exception.errorCode());
        } catch (RuntimeException exception) {
            if (isRowLimitFailure(exception)) {
                return permanent(ERROR_ROW_LIMIT);
            }
            return retryable(ERROR_EXECUTION_FAILED);
        }
    }

    private ExchangeTemplateVersion requireTemplateVersion(AsyncJob job, ExportJobPayload payload) {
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
        requireDigest(payload.templateDigest(), version.contentDigest());
        if (version.queryVersionId() == null
                || !Objects.equals(version.queryVersionId(), payload.queryVersionId())) {
            throw DataExchangeJobException.permanent(ERROR_CONFIGURATION, "template query version changed");
        }
        return version;
    }

    private ExchangeQueryVersion requireQueryVersion(AsyncJob job, ExportJobPayload payload) {
        ExchangeQueryVersion version = queries.findVersion(job.sourceAppId(), job.tenantId(), payload.queryVersionId())
                .orElseThrow(() -> DataExchangeJobException.notFound("query version", payload.queryVersionId()));
        requireExecutableWhenPinned(version.isExecutableWhenPinned());
        requireDigest(payload.queryDigest(), version.contentDigest());
        return version;
    }

    private ExchangeDataSourceVersion requireDataSourceVersion(
            AsyncJob job,
            ExportJobPayload payload,
            ExchangeQueryVersion queryVersion
    ) {
        if (!Objects.equals(queryVersion.dataSourceVersionId(), payload.dataSourceVersionId())
                || !Objects.equals(queryVersion.dataSourceVersionDigest(), payload.dataSourceDigest())) {
            throw DataExchangeJobException.permanent(ERROR_CONFIGURATION, "query data source version changed");
        }
        ExchangeDataSourceVersion version = dataSources.findVersionForAcquisition(
                        job.sourceAppId(),
                        queryVersion.dataSourceId(),
                        payload.dataSourceVersionId(),
                        payload.dataSourceDigest()
                )
                .or(() -> dataSources.findVersion(
                        job.sourceAppId(), job.tenantId(), payload.dataSourceVersionId()))
                .orElseThrow(() -> DataExchangeJobException.notFound(
                        "data source version",
                        payload.dataSourceVersionId()
                ));
        requireExecutableWhenPinned(version.isExecutableWhenPinned());
        requireDigest(payload.dataSourceDigest(), version.contentDigest());
        return version;
    }

    private void checkDataSourceGrant(AsyncJob job, ExchangeQueryVersion queryVersion) {
        Optional<ExchangeDataSource> source =
                dataSources.findForAcquisition(job.sourceAppId(), queryVersion.dataSourceId());
        if (source.isEmpty()) {
            return;
        }
        ExchangeDataSource dataSource = source.get();
        if (!dataSource.enabled()) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_EXPORT_DATA_SOURCE_DISABLED",
                    "data source is disabled"
            );
        }
        if (dataSource.scope() == MetadataScope.APP
                && !dataSources.hasActiveGrant(job.sourceAppId(), dataSource.dataSourceId(), job.tenantId())) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_EXPORT_DATA_SOURCE_GRANT_REVOKED",
                    "data source grant is unavailable"
            );
        }
    }

    private GeneratedSpreadsheet generateSpreadsheet(
            ExportFileAttempt attempt,
            ExchangeTemplateVersion templateVersion,
            TemplateWriteDefinition definition,
            int maxRows,
            RowBatchSource rows
    ) {
        if (templateVersion.processingMode() == ExchangeProcessingMode.TEMPLATE_FILL) {
            Path templatePath = downloadTemplate(attempt, templateVersion);
            try {
                return spreadsheets.fillTemplate(new SpreadsheetFillRequest(
                        templatePath,
                        definition.sheetName(),
                        definition.headers(),
                        maxRows,
                        definition.filenamePrefix()
                ), rows);
            } finally {
                deleteQuietly(templatePath);
            }
        }
        SpreadsheetFormat format = SpreadsheetFormat.valueOf(attempt.payload().outputFormat().toUpperCase(Locale.ROOT));
        return spreadsheets.writeDirect(new SpreadsheetWriteRequest(
                format,
                definition.sheetName(),
                definition.headers(),
                maxRows,
                definition.filenamePrefix()
        ), rows);
    }

    private Path downloadTemplate(ExportFileAttempt attempt, ExchangeTemplateVersion templateVersion) {
        if (templateVersion.templateFileCode() == null) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_EXPORT_TEMPLATE_FILE_MISSING",
                    "template file is missing"
            );
        }
        try {
            InternalFileHandle handle = files.openExportTemplate(attempt, templateVersion.templateFileCode());
            URI uri = handle.url();
            return RemoteExchangeFileDownloader.download(uri, "saasforge-export-template-", ".xlsx");
        } catch (Exception exception) {
            throw DataExchangeJobException.retryable(
                    "EXCHANGE_EXPORT_TEMPLATE_DOWNLOAD_FAILED",
                    "template download failed",
                    exception
            );
        }
    }

    private RowBatchSource rowsFromQuery(AsyncJob job, SecurityContext context, PublishedQueryExportRequest request,
            String stampDigest, List<String> headers) {
        return consumer -> {
            long[] rowNumber = {0};
            try {
                publishedQueries.streamExport(context, request, stampDigest, job, batch -> {
                    List<SpreadsheetRow> rows = new ArrayList<>(batch.size());
                    for (Map<String, Object> row : batch) {
                        if (!row.keySet().containsAll(headers)) {
                            throw DataExchangeJobException.permanent("EXCHANGE_EXPORT_HEADERS_INVALID", "export header is not a published column");
                        }
                        rows.add(new SpreadsheetRow(++rowNumber[0], spreadsheetCells(row, headers)));
                    }
                    if (!rows.isEmpty()) consumer.accept(new SpreadsheetBatch(rows));
                });
            } catch (IllegalStateException exception) {
                if ("published query execution stamp is stale".equals(exception.getMessage())) {
                    throw DataExchangeJobException.permanent("EXCHANGE_EXPORT_AUTHORIZATION_CHANGED", "export authorization changed");
                }
                throw exception;
            }
        };
    }

    private TemplateWriteDefinition parseDefinition(String definitionJson) {
        try {
            JsonNode root = objectMapper.readTree(definitionJson);
            String sheetName = text(root, "sheetName", "Sheet1");
            String filenamePrefix = text(root, "filenamePrefix", "data-exchange-export");
            List<String> headers = headers(root);
            if (headers.isEmpty()) {
                throw DataExchangeJobException.permanent(
                        "EXCHANGE_EXPORT_HEADERS_MISSING",
                        "export headers are missing"
                );
            }
            return new TemplateWriteDefinition(sheetName, headers, filenamePrefix);
        } catch (DataExchangeJobException exception) {
            throw exception;
        } catch (Exception exception) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_EXPORT_TEMPLATE_DEFINITION_INVALID",
                    "template definition is invalid"
            );
        }
    }

    private static Map<String, String> spreadsheetCells(Map<String, Object> row, List<String> headers) {
        Map<String, String> cells = new LinkedHashMap<>();
        for (String header : headers) {
            Object value = row.get(header);
            cells.put(header, value == null ? "" : String.valueOf(value));
        }
        return cells;
    }

    private static Map<String, Object> resultPayload(
            ArchivedExchangeFile archived,
            Long templateVersionId,
            long rowCount
    ) {
        return Map.of(
                "businessOutcome", ExchangeBusinessOutcome.EXPORTED.name(),
                "resultFileCode", archived.fileCode(),
                "rowCount", rowCount,
                "templateVersionId", templateVersionId.toString()
        );
    }

    private static int maxRows(ExchangeTemplateVersion templateVersion, ExchangeQueryVersion queryVersion) {
        return Math.min(
                Math.min(templateVersion.maxRows(), queryVersion.maxRows()),
                Integer.MAX_VALUE
        );
    }

    private Duration timeout(ExchangeTemplateVersion templateVersion, ExchangeQueryVersion queryVersion) {
        int seconds = Math.min(templateVersion.timeoutSeconds(), queryVersion.queryTimeoutSeconds());
        seconds = Math.min(seconds, Math.max(1, properties.getLimits().getStatementTimeoutMillis() / 1_000));
        return Duration.ofSeconds(Math.max(1, seconds));
    }

    private static void requireAcceptedVersion(ExchangeVersionStatus status) {
        if (status != ExchangeVersionStatus.PUBLISHED && status != ExchangeVersionStatus.ARCHIVED) {
            throw DataExchangeJobException.permanent(
                    ERROR_CONFIGURATION,
                    "configuration version is not executable"
            );
        }
    }

    private static void requireExecutableWhenPinned(boolean executable) {
        if (!executable) {
            throw DataExchangeJobException.permanent(
                    ERROR_CONFIGURATION,
                    "configuration version is not executable"
            );
        }
    }

    private static void requireDigest(String expected, String actual) {
        if (!Objects.equals(expected, actual)) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_EXPORT_DIGEST_MISMATCH",
                    "configuration digest mismatch"
            );
        }
    }

    private static List<String> headers(JsonNode root) {
        JsonNode headers = root.get("headers");
        if (headers != null && headers.isArray()) {
            List<String> values = new ArrayList<>();
            headers.forEach(node -> {
                if (node.isTextual() && !node.asText().isBlank()) {
                    values.add(node.asText());
                }
            });
            return List.copyOf(values);
        }
        JsonNode columns = root.get("columns");
        if (columns != null && columns.isArray()) {
            List<String> values = new ArrayList<>();
            columns.forEach(node -> {
                if (node.isObject()) {
                    String value = text(node, "header", null);
                    if (value == null) {
                        value = text(node, "label", null);
                    }
                    if (value == null) {
                        value = text(node, "name", null);
                    }
                    if (value != null && !value.isBlank()) {
                        values.add(value);
                    }
                }
            });
            return List.copyOf(values);
        }
        return List.of();
    }

    private static String text(JsonNode root, String fieldName, String fallback) {
        JsonNode value = root.get(fieldName);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            return fallback;
        }
        return value.asText();
    }

    private static boolean isRowLimitFailure(Throwable exception) {
        Throwable current = exception;
        while (current != null) {
            if (current instanceof ExportRowLimitExceededException) {
                return true;
            }
            String message = current.getMessage();
            if (ERROR_ROW_LIMIT.equals(message)
                    || (message != null && message.contains("ROW_LIMIT"))) {
                return true;
            }
            if (current instanceof SqlQueryExecutionException
                    && ERROR_ROW_LIMIT.equals(current.getMessage())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static AsyncStepResult permanent(String errorCode) {
        return AsyncStepResult.permanentFailure(errorCode);
    }

    private static AsyncStepResult retryable(String errorCode) {
        return AsyncStepResult.failure(errorCode);
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (Exception ignored) {
            // Temporary file cleanup failures are handled by OS/container lifecycle.
        }
    }

    private static void closeQuietly(GeneratedSpreadsheet generated) {
        if (generated == null) {
            return;
        }
        try {
            generated.close();
        } catch (Exception ignored) {
            // Temporary file cleanup failures are handled by OS/container lifecycle.
        }
    }

    private record TemplateWriteDefinition(
            String sheetName,
            List<String> headers,
            String filenamePrefix
    ) {
        private TemplateWriteDefinition {
            headers = List.copyOf(headers);
        }
    }
}
