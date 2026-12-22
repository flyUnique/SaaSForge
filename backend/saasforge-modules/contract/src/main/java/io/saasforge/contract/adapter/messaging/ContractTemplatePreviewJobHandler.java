package io.saasforge.contract.adapter.messaging;

import io.saasforge.common.crypto.Sha256Digests;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.contract.application.ContractException;
import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.contract.application.ContractPdfLayoutValidator;
import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.saasforge.contract.application.ContractTemplatePreviewDigest;
import io.saasforge.contract.application.ContractTemplatePreviewJobPayload;
import io.saasforge.contract.application.ContractTemplatePreviewJobView;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.ContractDocumentRenderPort.ContractRenderRequest;
import io.saasforge.contract.port.ContractDocumentRenderPort.RenderedContractDocument;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractFilePort.StoredContractFile;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.contract.port.ContractPdfConversionPort.KeywordQuery;
import io.saasforge.contract.port.ContractPdfConversionPort.SourceDocument;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.error.ErrorType;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ContractTemplatePreviewJobHandler implements AsyncJobHandler {

    public static final String JOB_TYPE = "contract_template_preview";
    public static final String BIZ_TYPE = "CONTRACT_TEMPLATE_PREVIEW";
    private static final String PRIVATE_UPLOAD_STEP = "esign-document-upload";
    private static final String STALE = "CONTRACT_TEMPLATE_PREVIEW_STALE";
    private static final String UNKNOWN_FAILURE = "CONTRACT_PDF_CONVERSION_FAILED";
    private static final Set<String> RETRYABLE_CODES = Set.of(
            "CONTRACT_PDF_CONVERSION_UNAVAILABLE",
            "CONTRACT_PDF_CONVERSION_FAILED",
            "CONTRACT_PDF_CONVERSION_TIMEOUT"
    );

    private final ContractTemplateRepository templateRepository;
    private final ContractTemplateVersionRepository versionRepository;
    private final ContractDocumentRenderPort renderPort;
    private final ContractPdfConversionPort conversionPort;
    private final ContractPdfLayoutValidator layoutValidator;
    private final ContractFilePort filePort;
    private final ObjectMapper objectMapper;
    private final ContractPdfWorkflowMetrics metrics;
    private final AppContextResolver appContextResolver;

    public ContractTemplatePreviewJobHandler(
            ContractTemplateRepository templateRepository,
            ContractTemplateVersionRepository versionRepository,
            ContractDocumentRenderPort renderPort,
            ContractPdfConversionPort conversionPort,
            ContractPdfLayoutValidator layoutValidator,
            ContractFilePort filePort,
            ObjectMapper objectMapper,
            AppContextResolver appContextResolver
    ) {
        this(templateRepository, versionRepository, renderPort, conversionPort, layoutValidator, filePort,
                objectMapper, ContractPdfWorkflowMetrics.noop(), appContextResolver);
    }

    public ContractTemplatePreviewJobHandler(
            ContractTemplateRepository templateRepository,
            ContractTemplateVersionRepository versionRepository,
            ContractDocumentRenderPort renderPort,
            ContractPdfConversionPort conversionPort,
            ContractPdfLayoutValidator layoutValidator,
            ContractFilePort filePort,
            ObjectMapper objectMapper,
            ContractPdfWorkflowMetrics metrics,
            AppContextResolver appContextResolver
    ) {
        this.templateRepository = Objects.requireNonNull(templateRepository, "templateRepository");
        this.versionRepository = Objects.requireNonNull(versionRepository, "versionRepository");
        this.renderPort = Objects.requireNonNull(renderPort, "renderPort");
        this.conversionPort = Objects.requireNonNull(conversionPort, "conversionPort");
        this.layoutValidator = Objects.requireNonNull(layoutValidator, "layoutValidator");
        this.filePort = Objects.requireNonNull(filePort, "filePort");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver");
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        try {
            AsyncJob requiredJob = Objects.requireNonNull(job, "job must not be null");
            validatePrivateCheckpoint(requiredJob.steps());
            ContractTemplatePreviewJobPayload payload = validateJob(requiredJob);
            SecurityContext context = systemContext(requiredJob);
            renderPort.validateReference(
                    requiredJob.sourceAppId(),
                    Long.valueOf(payload.documentTemplateId()),
                    Long.valueOf(payload.documentRevisionId()),
                    Long.valueOf(payload.documentMappingId())
            );
            RenderedContractDocument rendered = renderPort.render(new ContractRenderRequest(
                    requiredJob.sourceAppId(),
                    Long.valueOf(payload.documentTemplateId()),
                    Long.valueOf(payload.documentRevisionId()),
                    Long.valueOf(payload.documentMappingId()),
                    payload.sampleData()
            ));
            List<KeywordQuery> keywords = payload.signFields().stream()
                    .filter(field -> field.positionType() == EsignSignFieldPositionType.KEYWORD)
                    .map(field -> new KeywordQuery(field.fieldKey(), field.keyword()))
                    .toList();
            ContractPdfDocument document = conversionPort.convert(
                    context,
                    requiredJob.jobId(),
                    new SourceDocument(rendered.filename(), rendered.contentType(), rendered.content()),
                    keywords,
                    observer(ContractPdfWorkflowMetrics.Flow.PREVIEW)
            );
            ContractPdfLayoutValidator.ValidationResult validated;
            try {
                validated = observed(
                        ContractPdfWorkflowMetrics.Flow.PREVIEW,
                        ContractPdfWorkflowMetrics.Phase.LAYOUT_VALIDATION,
                        () -> layoutValidator.validate(document, payload.signFields())
                );
                recordSelectedKeywords(ContractPdfWorkflowMetrics.Flow.PREVIEW, payload.signFields());
            } catch (ContractException exception) {
                recordKeywordFailure(ContractPdfWorkflowMetrics.Flow.PREVIEW, exception);
                throw exception;
            }
            StoredContractFile stored = observed(
                    ContractPdfWorkflowMetrics.Flow.PREVIEW,
                    ContractPdfWorkflowMetrics.Phase.FILE_SAVE,
                    () -> filePort.savePreviewFile(
                            context, requiredJob.jobId(), requiredJob.idempotencyKey(), document)
            );
            if (!stored.checksumSha256().equals(document.checksumSha256())) {
                throw staleException();
            }
            return AsyncJobResult.success(publicResult(
                    requiredJob, payload, document, validated, stored));
        } catch (ContractException exception) {
            String code = ContractTemplatePreviewJobView.isSafeErrorCode(exception.errorCode())
                    ? exception.errorCode() : UNKNOWN_FAILURE;
            return RETRYABLE_CODES.contains(code)
                    ? AsyncJobResult.failure(code)
                    : AsyncJobResult.permanentFailure(code);
        } catch (RuntimeException exception) {
            return AsyncJobResult.failure(UNKNOWN_FAILURE);
        }
    }

    private ContractTemplatePreviewJobPayload validateJob(AsyncJob job) {
        if (job.tenantId() == null || job.tenantId() < 1
                || job.sourceAppId() == null || job.sourceAppId() < 1
                || job.jobId() == null || job.jobId() < 1
                || job.status() != AsyncJobStatus.RUNNING
                || !JOB_TYPE.equals(job.jobType())
                || !BIZ_TYPE.equals(job.bizType())
                || job.idempotencyKey() == null
                || !job.idempotencyKey().matches("ctpa-[0-9a-f]{64}")) {
            throw staleException();
        }
        ContractTemplatePreviewJobPayload payload;
        try {
            payload = ContractTemplatePreviewJobPayload.fromAsyncPayload(objectMapper, job.payload());
        } catch (RuntimeException exception) {
            throw staleException();
        }
        Long templateId = Long.valueOf(payload.templateId());
        Long versionId = Long.valueOf(payload.versionId());
        templateRepository.findById(job.sourceAppId(), templateId)
                .orElseThrow(ContractTemplatePreviewJobHandler::staleException);
        ContractTemplateVersion version = versionRepository.findById(job.sourceAppId(), versionId)
                .filter(candidate -> candidate.templateId().equals(templateId))
                .orElseThrow(ContractTemplatePreviewJobHandler::staleException);
        if (payload.versionNo() != version.rowVersionNo()) {
            throw staleException();
        }
        String expectedInputHash = ContractTemplatePreviewDigest.calculate(
                job.sourceAppId(),
                templateId,
                versionId,
                Long.valueOf(payload.documentTemplateId()),
                Long.valueOf(payload.documentRevisionId()),
                Long.valueOf(payload.documentMappingId()),
                payload.sampleData(),
                payload.signFields()
        );
        String expectedReuseKey = "ctpr-" + sha256(job.tenantId() + "\n"
                + job.sourceAppId() + "\n" + versionId + "\n" + expectedInputHash);
        if (!payload.inputHash().equals(expectedInputHash) || !job.bizId().equals(expectedReuseKey)) {
            throw staleException();
        }
        return payload;
    }

    private static Map<String, Object> publicResult(
            AsyncJob job,
            ContractTemplatePreviewJobPayload payload,
            ContractPdfDocument document,
            ContractPdfLayoutValidator.ValidationResult validated,
            StoredContractFile stored
    ) {
        List<Map<String, Object>> pages = document.pages().stream().map(page -> Map.<String, Object>of(
                "pageNo", page.pageNo(),
                "width", page.width(),
                "height", page.height(),
                "rotation", page.rotation()
        )).toList();
        List<Map<String, Object>> keywordMatches = new ArrayList<>();
        for (ContractPdfDocument.FieldKeywordMatches group : document.keywordMatches()) {
            for (ContractPdfDocument.KeywordMatch match : group.matches()) {
                keywordMatches.add(Map.of(
                        "fieldKey", group.fieldKey(),
                        "occurrence", match.occurrence(),
                        "pageNo", match.pageNo(),
                        "x", match.x(),
                        "y", match.y()
                ));
            }
        }
        List<Map<String, Object>> resolvedFields = validated.resolvedFields().stream()
                .map(field -> Map.<String, Object>of(
                        "fieldKey", field.fieldKey(),
                        "positionType", field.positionType().name(),
                        "pageNo", field.pageNo(),
                        "x", field.x(),
                        "y", field.y(),
                        "width", field.width(),
                        "height", field.height()
                )).toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("previewId", job.idempotencyKey());
        result.put("fileCode", stored.fileCode());
        result.put("pdfChecksum", document.checksumSha256());
        result.put("pageCount", document.pages().size());
        result.put("pages", pages);
        result.put("keywordMatches", List.copyOf(keywordMatches));
        result.put("resolvedFields", resolvedFields);
        result.put("inputHash", payload.inputHash());
        return Map.copyOf(result);
    }

    private ContractPdfConversionPort.PhaseObserver observer(ContractPdfWorkflowMetrics.Flow flow) {
        return (phase, outcome, duration) -> metrics.recordDuration(flow, phase, outcome, duration);
    }

    private <T> T observed(
            ContractPdfWorkflowMetrics.Flow flow,
            ContractPdfWorkflowMetrics.Phase phase,
            ObservedOperation<T> operation
    ) {
        long startedAt = System.nanoTime();
        try {
            T result = operation.invoke();
            metrics.recordDuration(flow, phase, ContractPdfWorkflowMetrics.Outcome.SUCCESS,
                    elapsed(startedAt));
            return result;
        } catch (ContractException exception) {
            metrics.recordDuration(flow, phase, contractOutcome(exception), elapsed(startedAt));
            throw exception;
        } catch (RuntimeException exception) {
            metrics.recordDuration(flow, phase, ContractPdfWorkflowMetrics.Outcome.FAILURE,
                    elapsed(startedAt));
            throw exception;
        }
    }

    private static Duration elapsed(long startedAt) {
        long elapsed = System.nanoTime() - startedAt;
        return elapsed < 0 ? Duration.ZERO : Duration.ofNanos(elapsed);
    }

    private static ContractPdfWorkflowMetrics.Outcome contractOutcome(ContractException exception) {
        return "CONTRACT_PDF_CONVERSION_TIMEOUT".equals(exception.errorCode())
                ? ContractPdfWorkflowMetrics.Outcome.TIMEOUT
                : ContractPdfWorkflowMetrics.Outcome.FAILURE;
    }

    private void recordSelectedKeywords(
            ContractPdfWorkflowMetrics.Flow flow,
            List<io.saasforge.contract.domain.ContractSignFieldDefinition> fields
    ) {
        for (io.saasforge.contract.domain.ContractSignFieldDefinition field : fields) {
            if (field.positionType() == EsignSignFieldPositionType.KEYWORD) {
                metrics.recordKeywordOutcome(flow, ContractPdfWorkflowMetrics.KeywordOutcome.SELECTED);
            }
        }
    }

    private void recordKeywordFailure(ContractPdfWorkflowMetrics.Flow flow, ContractException exception) {
        if ("CONTRACT_SIGN_KEYWORD_NOT_FOUND".equals(exception.errorCode())) {
            metrics.recordKeywordOutcome(flow, ContractPdfWorkflowMetrics.KeywordOutcome.NOT_FOUND);
        } else if ("CONTRACT_SIGN_KEYWORD_AMBIGUOUS".equals(exception.errorCode())) {
            metrics.recordKeywordOutcome(flow, ContractPdfWorkflowMetrics.KeywordOutcome.AMBIGUOUS);
        }
    }

    @FunctionalInterface
    private interface ObservedOperation<T> {
        T invoke();
    }

    private static void validatePrivateCheckpoint(List<AsyncJobStep> steps) {
        List<AsyncJobStep> copied = List.copyOf(Objects.requireNonNull(steps, "steps must not be null"));
        if (copied.isEmpty()) {
            return;
        }
        if (copied.size() != 1) {
            throw staleException();
        }
        AsyncJobStep step = copied.getFirst();
        if (!PRIVATE_UPLOAD_STEP.equals(step.stepName())) {
            throw staleException();
        }
        if (step.status() == AsyncJobStepStatus.SUCCEEDED) {
            if (!step.resultPayload().keySet().equals(Set.of("providerFileId"))
                    || !(step.resultPayload().get("providerFileId") instanceof String providerFileId)
                    || providerFileId.isBlank()
                    || step.errorMessage() != null) {
                throw staleException();
            }
            return;
        }
        if (step.status() == AsyncJobStepStatus.RUNNING) {
            if (!step.resultPayload().isEmpty()
                    || step.errorMessage() == null
                    || !step.errorMessage().matches("reservation-attempt:[1-9][0-9]*")) {
                throw staleException();
            }
            return;
        }
        if (step.status() == AsyncJobStepStatus.FAILED && step.resultPayload().isEmpty()) {
            return;
        }
        throw staleException();
    }

    private SecurityContext systemContext(AsyncJob job) {
        return SecurityContext.systemExecution(
                new TenantContext(job.tenantId(), "tenant-" + job.tenantId(), "PLATFORM",
                        "Tenant " + job.tenantId(), 0L),
                appContext(job.sourceAppId()),
                job.traceId(),
                "async_job:" + job.jobId()
        );
    }

    private AppContext appContext(Long appId) {
        return appContextResolver.requireAppContext(appId);
    }

    private static ContractException staleException() {
        return new ContractException(ErrorType.CONFLICT, STALE, "contract template preview is stale");
    }

    private static String sha256(String value) {
        return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8));
    }
}
