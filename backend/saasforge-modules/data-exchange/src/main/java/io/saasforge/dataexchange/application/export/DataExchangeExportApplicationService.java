package io.saasforge.dataexchange.application.export;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.job.DataExchangeJobException;
import io.saasforge.dataexchange.application.job.DataExchangeJobView;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ExportAcceptanceRepository;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.error.ErrorType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public class DataExchangeExportApplicationService {

    private static final Logger log = LoggerFactory.getLogger(DataExchangeExportApplicationService.class);

    public static final String JOB_TYPE = "data_exchange_export";
    public static final String BIZ_TYPE_TEMPLATE_VERSION = "data_exchange_template_version";

    private final ExchangeTemplateRepository templates;
    private final ExchangeQueryRepository queries;
    private final ExchangeDataSourceRepository dataSources;
    private final AsyncJobService jobs;
    private final PublishedExchangeQueryReadService publishedQueries;
    private final AsyncJobRepository jobRecords;
    private final ExportAcceptanceRepository acceptances;

    public DataExchangeExportApplicationService(
            ExchangeTemplateRepository templates,
            ExchangeQueryRepository queries,
            ExchangeDataSourceRepository dataSources,
            AsyncJobService jobs,
            PublishedExchangeQueryReadService publishedQueries,
            AsyncJobRepository jobRecords,
            ExportAcceptanceRepository acceptances
    ) {
        this.templates = Objects.requireNonNull(templates, "templates must not be null");
        this.queries = Objects.requireNonNull(queries, "queries must not be null");
        this.dataSources = Objects.requireNonNull(dataSources, "dataSources must not be null");
        this.jobs = Objects.requireNonNull(jobs, "jobs must not be null");
        this.publishedQueries = Objects.requireNonNull(publishedQueries, "publishedQueries");
        this.jobRecords = Objects.requireNonNull(jobRecords);
        this.acceptances = Objects.requireNonNull(acceptances);
    }

    @Transactional
    public DataExchangeJobView submit(SubmitExportCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = command.context();
        requirePermission(context);
        SpreadsheetFormat outputFormat = parseOutputFormat(command.outputFormat());
        ExchangeTemplateVersion templateVersion = templates.findVersion(
                        context.appId(),
                        context.tenantId(),
                        command.templateVersionId()
                )
                .orElseThrow(() -> DataExchangeJobException.notFound("template version", command.templateVersionId()));
        ExchangeTemplate template = templates.findForManagement(context.appId(), context.tenantId(), templateVersion.templateId())
                .or(() -> templates.findAppShared(context.appId(), templateVersion.templateId()))
                .orElseThrow(() -> DataExchangeJobException.notFound("template", templateVersion.templateId()));
        requirePublished("template", templateVersion.status());
        requireExportTemplate(template, templateVersion);

        ExchangeQueryVersion queryVersion = templatesQueryVersion(context, templateVersion);
        ExchangeQuery query = queries.findForManagement(context.appId(), context.tenantId(), queryVersion.queryId())
                .or(() -> queries.findAppShared(context.appId(), queryVersion.queryId()))
                .orElseThrow(() -> DataExchangeJobException.notFound("query", queryVersion.queryId()));
        requirePublished("query", queryVersion.status());
        requireCurrentPublished("query", query.enabled(), query.currentPublishedVersionId(), queryVersion.versionId());
        var executionStamp = publishedQueries.resolveExecutionStamp(context, queryVersion.versionId());

        ExchangeDataSourceVersion dataSourceVersion = dataSources.findVersion(
                        context.appId(),
                        context.tenantId(),
                        queryVersion.dataSourceVersionId()
                )
                .orElseThrow(() -> DataExchangeJobException.notFound(
                        "data source version",
                        queryVersion.dataSourceVersionId()
                ));
        requireSameDigest(
                "EXCHANGE_EXPORT_DATA_SOURCE_DIGEST_MISMATCH",
                queryVersion.dataSourceVersionDigest(),
                dataSourceVersion.contentDigest()
        );
        requirePublished("data source", dataSourceVersion.status());
        ExchangeDataSource dataSource = dataSources.findForManagement(
                        context.appId(), context.tenantId(), dataSourceVersion.dataSourceId())
                .or(() -> dataSources.findAppShared(context.appId(), dataSourceVersion.dataSourceId()))
                .orElseThrow(() -> DataExchangeJobException.notFound("data source", dataSourceVersion.dataSourceId()));
        requireCurrentPublished(
                "data source",
                dataSource.enabled(),
                dataSource.currentPublishedVersionId(),
                dataSourceVersion.versionId()
        );
        if (dataSource.scope() == MetadataScope.APP
                && !dataSources.hasActiveGrant(context.appId(), dataSource.dataSourceId(), context.tenantId())) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_EXPORT_DATA_SOURCE_GRANT_REVOKED",
                    "data source grant is unavailable"
            );
        }

        AsyncJob existing = null;
        if (command.idempotencyKey() != null) {
            jobRecords.lockSubmission(ExecutionScope.APP, context.tenantId(), context.appId(), command.idempotencyKey());
            existing = jobs.findByIdempotencyKey(ExecutionScope.APP, context.tenantId(), context.appId(), command.idempotencyKey())
                    .filter(job -> context.appId().equals(job.sourceAppId())).orElse(null);
        }
        if (existing != null) {
            requireSameIdempotentJob(existing, templateVersion.versionId());
            log.info(
                    "dataExchangeExportJobReused tenantId={} jobId={} templateId={} templateVersionId={} status={} traceId={}",
                    context.tenantId(),
                    existing.jobId(),
                    template.templateId(),
                    templateVersion.versionId(),
                    existing.status(),
                    context.traceId()
            );
            return DataExchangeJobView.from(existing);
        }

        ExportJobPayload payload = new ExportJobPayload(
                templateVersion.versionId(),
                templateVersion.contentDigest(),
                queryVersion.versionId(),
                queryVersion.contentDigest(),
                dataSourceVersion.versionId(),
                dataSourceVersion.contentDigest(),
                executionStamp.digest(),
                outputFormat.name(),
                command.parameters()
        );
        AsyncJob job = jobs.submit(
                new SubmitAsyncJobCommand(
                        context.tenantId(),
                        context.appId(),
                        JOB_TYPE,
                        BIZ_TYPE_TEMPLATE_VERSION,
                        templateVersion.versionId().toString(),
                        payload.toPayload(),
                        3,
                        command.idempotencyKey(),
                        AsyncJobTriggerMode.THREAD,
                        0,
                        Duration.ofSeconds(templateVersion.timeoutSeconds())
                ),
                new AsyncJobRequester(
                        context.actor().actorType(),
                        context.actor().actorId()
                )
        );
        acceptances.insert(new ExportAcceptance(context.tenantId(), context.appId(), job.jobId(),
                templateVersion.versionId(), context.actor().actorId(), job.createdAt()));
        log.info(
                "dataExchangeExportJobSubmitted tenantId={} jobId={} templateId={} templateVersionId={} queryVersionId={} dataSourceVersionId={} outputFormat={} status={} traceId={}",
                context.tenantId(),
                job.jobId(),
                template.templateId(),
                templateVersion.versionId(),
                queryVersion.versionId(),
                dataSourceVersion.versionId(),
                outputFormat,
                job.status(),
                context.traceId()
        );
        return DataExchangeJobView.from(job);
    }

    private ExchangeQueryVersion templatesQueryVersion(SecurityContext context, ExchangeTemplateVersion templateVersion) {
        Long queryVersionId = templateVersion.queryVersionId();
        if (queryVersionId == null) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_EXPORT_QUERY_MISSING",
                    "export template has no query version"
            );
        }
        return queries.findVersion(context.appId(), context.tenantId(), queryVersionId)
                .orElseThrow(() -> DataExchangeJobException.notFound("query version", queryVersionId));
    }

    private static void requirePermission(SecurityContext context) {
        if (context.actor().actorType() != PrincipalType.SYS_USER
                || !context.hasPermission(ExchangePermissionCodes.JOB_EXPORT)) {
            throw DataExchangeJobException.forbidden(ExchangePermissionCodes.JOB_EXPORT);
        }
    }

    private static void requireSameIdempotentJob(AsyncJob existing, Long templateVersionId) {
        if (!JOB_TYPE.equals(existing.jobType())
                || !BIZ_TYPE_TEMPLATE_VERSION.equals(existing.bizType())
                || !String.valueOf(templateVersionId).equals(existing.bizId())) {
            throw DataExchangeJobException.permanent(
                    ErrorType.CONFLICT,
                    "EXCHANGE_JOB_IDEMPOTENCY_CONFLICT",
                    "idempotency key belongs to another job"
            );
        }
    }

    private static void requireExportTemplate(ExchangeTemplate template, ExchangeTemplateVersion version) {
        if (template.direction() != ExchangeDirection.EXPORT) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_EXPORT_TEMPLATE_DIRECTION_INVALID",
                    "template is not an export template"
            );
        }
        if (version.processingMode() == ExchangeProcessingMode.STRICT_TEMPLATE) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_EXPORT_TEMPLATE_MODE_INVALID",
                    "strict templates are import-only"
            );
        }
        requireCurrentPublished("template", template.enabled(), template.currentPublishedVersionId(), version.versionId());
    }

    private static void requireCurrentPublished(
            String resource,
            boolean enabled,
            Long currentPublishedVersionId,
            Long versionId
    ) {
        if (!enabled || !Objects.equals(currentPublishedVersionId, versionId)) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_EXPORT_CONFIGURATION_NOT_CURRENT",
                    resource + " version is not current"
            );
        }
    }

    private static void requirePublished(String resource, ExchangeVersionStatus status) {
        if (status != ExchangeVersionStatus.PUBLISHED) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_EXPORT_CONFIGURATION_NOT_PUBLISHED",
                    resource + " version is not published"
            );
        }
    }

    private static void requireSameDigest(String errorCode, String expected, String actual) {
        if (!Objects.equals(expected, actual)) {
            throw DataExchangeJobException.permanent(errorCode, "configuration digest mismatch");
        }
    }

    private static SpreadsheetFormat parseOutputFormat(String outputFormat) {
        String normalized = outputFormat.trim().toUpperCase(Locale.ROOT);
        try {
            return SpreadsheetFormat.valueOf(normalized);
        } catch (IllegalArgumentException exception) {
            throw DataExchangeJobException.badRequest(
                    "EXCHANGE_EXPORT_FORMAT_UNSUPPORTED",
                    "unsupported export format"
            );
        }
    }
}
