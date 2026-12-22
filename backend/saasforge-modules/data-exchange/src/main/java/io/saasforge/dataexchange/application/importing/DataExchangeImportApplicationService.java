package io.saasforge.dataexchange.application.importing;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.file.ArchivedExchangeFile;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.job.DataExchangeJobException;
import io.saasforge.dataexchange.application.job.DataExchangeJobView;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.spreadsheet.SpreadsheetFormat;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import io.saasforge.error.ErrorType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public class DataExchangeImportApplicationService {

    private static final Logger log = LoggerFactory.getLogger(DataExchangeImportApplicationService.class);

    public static final String JOB_TYPE = "data_exchange_import";
    public static final String BIZ_TYPE_TEMPLATE_VERSION = "data_exchange_template_version";
    public static final String WAITING_SOURCE_DESCRIPTION = "waiting for import source";
    public static final String WAITING_CONFIRMATION_DESCRIPTION = "waiting for import confirmation";

    private final ExchangeTemplateRepository templates;
    private final ExchangeFilePort files;
    private final ImportHandlerRegistry importHandlers;
    private final AsyncJobService jobs;
    private final AsyncJobRepository jobRepository;
    private final AsyncJobControlService jobControl;
    private final AsyncJobProgressService progress;
    private final DataExchangeProperties properties;

    public DataExchangeImportApplicationService(
            ExchangeTemplateRepository templates,
            ExchangeFilePort files,
            ImportHandlerRegistry importHandlers,
            AsyncJobService jobs,
            AsyncJobRepository jobRepository,
            AsyncJobControlService jobControl,
            AsyncJobProgressService progress,
            DataExchangeProperties properties
    ) {
        this.templates = Objects.requireNonNull(templates, "templates must not be null");
        this.files = Objects.requireNonNull(files, "files must not be null");
        this.importHandlers = Objects.requireNonNull(importHandlers, "importHandlers must not be null");
        this.jobs = Objects.requireNonNull(jobs, "jobs must not be null");
        this.jobRepository = Objects.requireNonNull(jobRepository, "jobRepository must not be null");
        this.jobControl = Objects.requireNonNull(jobControl, "jobControl must not be null");
        this.progress = Objects.requireNonNull(progress, "progress must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    @Transactional
    public DataExchangeJobView create(CreateImportJobCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        SecurityContext context = command.context();
        requirePermission(context, ExchangePermissionCodes.JOB_IMPORT);
        ExchangeTemplateVersion version = templates.findVersion(
                        context.appId(),
                        context.tenantId(),
                        command.templateVersionId()
                )
                .orElseThrow(() -> DataExchangeJobException.notFound(
                        "template version",
                        command.templateVersionId()
                ));
        ExchangeTemplate template = templates.findForManagement(context.appId(), context.tenantId(), version.templateId())
                .or(() -> templates.findAppShared(context.appId(), version.templateId()))
                .orElseThrow(() -> DataExchangeJobException.notFound("template", version.templateId()));
        requireExecutableImportTemplate(template, version);
        importHandlers.requireCompatible(version);
        AsyncJob existing = command.idempotencyKey() == null
                ? null
                : jobs.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, context.tenantId(), context.appId(), command.idempotencyKey())
                        .filter(job -> context.appId().equals(job.sourceAppId()))
                        .orElse(null);
        if (existing != null) {
            requireSameIdempotentJob(existing, version.versionId());
            log.info(
                    "dataExchangeImportJobReused tenantId={} jobId={} templateId={} templateVersionId={} status={} traceId={}",
                    context.tenantId(),
                    existing.jobId(),
                    template.templateId(),
                    version.versionId(),
                    existing.status(),
                    context.traceId()
            );
            return DataExchangeJobView.from(existing);
        }
        AsyncJob job = jobs.submitWaitingInput(
                new SubmitAsyncJobCommand(
                        context.tenantId(),
                        context.appId(),
                        JOB_TYPE,
                        BIZ_TYPE_TEMPLATE_VERSION,
                        version.versionId().toString(),
                        payload(version),
                        3,
                        command.idempotencyKey(),
                        AsyncJobTriggerMode.THREAD,
                        0,
                        Duration.ofSeconds(version.timeoutSeconds())
                ),
                new AsyncJobRequester(
                        context.actor().actorType(),
                        context.actor().actorId()
                ),
                WAITING_SOURCE_DESCRIPTION
        );
        log.info(
                "dataExchangeImportJobCreated tenantId={} jobId={} templateId={} templateVersionId={} templateCode={} versionNo={} executionMode={} status={} traceId={}",
                context.tenantId(),
                job.jobId(),
                template.templateId(),
                version.versionId(),
                template.templateCode(),
                version.versionNo(),
                version.importExecutionMode(),
                job.status(),
                context.traceId()
        );
        return DataExchangeJobView.from(job);
    }

    public void requireSourceUpload(SecurityContext context, Long jobId) {
        requirePermission(context, ExchangePermissionCodes.JOB_IMPORT);
        AsyncJob job = requireImportJob(context, jobId);
        if (job.status() != AsyncJobStatus.WAITING_INPUT
                || !WAITING_SOURCE_DESCRIPTION.equals(job.progressDescription())) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_IMPORT_JOB_STATE_INVALID", "import job is not waiting for source");
        }
    }

    @Transactional
    public DataExchangeJobView startValidation(SecurityContext context, Long jobId) {
        requirePermission(context, ExchangePermissionCodes.JOB_IMPORT);
        AsyncJob job = requireImportJob(context, jobId);
        if (job.status() != AsyncJobStatus.WAITING_INPUT) {
            if (job.status() == AsyncJobStatus.PENDING || job.status() == AsyncJobStatus.RUNNING) {
                log.info(
                        "dataExchangeImportValidationStartSkipped tenantId={} jobId={} status={} traceId={}",
                        context.tenantId(),
                        jobId,
                        job.status(),
                        context.traceId()
                );
                return DataExchangeJobView.from(job);
            }
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_IMPORT_JOB_STATE_INVALID",
                    "import job is not waiting for source"
            );
        }
        ArchivedExchangeFile source = files.findByJobRole(
                        context.tenantId(), context.appId(),
                        jobId,
                        ExchangeFileRole.IMPORT_SOURCE
                )
                .orElseThrow(() -> DataExchangeJobException.permanent(
                        "EXCHANGE_IMPORT_SOURCE_MISSING",
                        "import source file is missing"
                ));
        requireXlsxSource(source);
        AsyncJob resumed = jobControl.resumeWaitingInput(context.tenantId(), context.appId(), jobId);
        log.info(
                "dataExchangeImportValidationStarted tenantId={} jobId={} status={} traceId={}",
                context.tenantId(),
                jobId,
                resumed.status(),
                context.traceId()
        );
        return DataExchangeJobView.from(resumed);
    }

    @Transactional
    public DataExchangeJobView confirm(SecurityContext context, Long jobId) {
        requirePermission(context, ExchangePermissionCodes.JOB_CONFIRM);
        AsyncJob job = requireImportJob(context, jobId);
        if (job.status() == AsyncJobStatus.PENDING || job.status() == AsyncJobStatus.RUNNING) {
            log.info(
                    "dataExchangeImportConfirmationSkipped tenantId={} jobId={} status={} traceId={}",
                    context.tenantId(),
                    jobId,
                    job.status(),
                    context.traceId()
            );
            return DataExchangeJobView.from(job);
        }
        if (job.status() != AsyncJobStatus.WAITING_INPUT
                || !WAITING_CONFIRMATION_DESCRIPTION.equals(job.progressDescription())) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_IMPORT_CONFIRMATION_STATE_INVALID",
                    "import job is not waiting for confirmation"
            );
        }
        if (!hasSucceededStep(job, "validate:template") || !hasSucceededStep(job, "validate:rows")) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_IMPORT_VALIDATION_INCOMPLETE",
                    "import validation is incomplete"
            );
        }
        progress.updateStepResult(
                context.tenantId(), context.appId(),
                jobId,
                "await:confirmation",
                AsyncJobStepStatus.SUCCEEDED,
                Map.of("mode", "USER_CONFIRMED"),
                null
        );
        AsyncJob resumed = jobControl.resumeWaitingInput(context.tenantId(), context.appId(), jobId);
        log.info(
                "dataExchangeImportConfirmed tenantId={} jobId={} status={} traceId={}",
                context.tenantId(),
                jobId,
                resumed.status(),
                context.traceId()
        );
        return DataExchangeJobView.from(resumed);
    }

    private AsyncJob requireImportJob(SecurityContext context, Long jobId) {
        AsyncJob job = jobRepository.findById(context.tenantId(), context.appId(), jobId)
                .orElseThrow(() -> DataExchangeJobException.notFound("import job", jobId));
        if (!JOB_TYPE.equals(job.jobType())) {
            throw DataExchangeJobException.notFound("import job", jobId);
        }
        return job;
    }

    private static void requirePermission(SecurityContext context, String permissionCode) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.actor().actorType() != PrincipalType.SYS_USER
                || !context.hasPermission(permissionCode)) {
            throw DataExchangeJobException.forbidden(permissionCode);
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

    private static void requireExecutableImportTemplate(
            ExchangeTemplate template,
            ExchangeTemplateVersion version
    ) {
        if (!template.enabled()
                || !Objects.equals(template.currentPublishedVersionId(), version.versionId())
                || template.direction() != ExchangeDirection.IMPORT
                || version.status() != ExchangeVersionStatus.PUBLISHED
                || version.processingMode() != ExchangeProcessingMode.STRICT_TEMPLATE
                || version.templateFileCode() == null
                || version.templateFileCode().isBlank()
                || version.importHandlerCode() == null
                || version.importHandlerCode().isBlank()
                || version.importCommitMode() == null
                || version.importExecutionMode() == null) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_IMPORT_TEMPLATE_INVALID",
                    "import template is not executable"
            );
        }
    }

    private static void requireXlsxSource(ArchivedExchangeFile source) {
        if (!SpreadsheetFormat.XLSX.contentType().equals(source.contentType())) {
            throw DataExchangeJobException.permanent(
                    "EXCHANGE_IMPORT_SOURCE_FORMAT_UNSUPPORTED",
                    "import source must be an .xlsx workbook"
            );
        }
    }

    private static boolean hasSucceededStep(AsyncJob job, String stepName) {
        return job.steps().stream()
                .anyMatch(step -> step.stepName().equals(stepName)
                        && step.status() == AsyncJobStepStatus.SUCCEEDED);
    }

    private Map<String, Object> payload(ExchangeTemplateVersion version) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("templateVersionId", version.versionId().toString());
        payload.put("templateDigest", version.contentDigest());
        payload.put("templateFileCode", version.templateFileCode());
        payload.put("importHandlerCode", version.importHandlerCode());
        payload.put("importCommitMode", version.importCommitMode().name());
        payload.put("importExecutionMode", version.importExecutionMode().name());
        payload.put("maxRows", Math.min(version.maxRows(), properties.getLimits().getMaxImportRows()));
        payload.put("timeoutSeconds", version.timeoutSeconds());
        if (version.importExecutionMode() == ImportExecutionMode.AUTO_EXECUTE) {
            payload.put("awaitConfirmationMode", "AUTO_EXECUTE");
        }
        return Map.copyOf(payload);
    }
}
