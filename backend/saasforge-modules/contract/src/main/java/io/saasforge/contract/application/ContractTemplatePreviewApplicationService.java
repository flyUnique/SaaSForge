package io.saasforge.contract.application;

import io.saasforge.common.crypto.Sha256Digests;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStateConflictException;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.application.command.CreateContractTemplatePreviewJobCommand;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractFilePort.StoredContractFile;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public class ContractTemplatePreviewApplicationService {

    private static final String JOB_TYPE = "contract_template_preview";
    private static final String BIZ_TYPE = "CONTRACT_TEMPLATE_PREVIEW";
    private static final Duration PREVIEW_TTL = Duration.ofHours(24);
    private static final Set<String> RESULT_KEYS = Set.of(
            "previewId", "fileCode", "pdfChecksum", "pageCount", "pages",
            "keywordMatches", "resolvedFields", "inputHash"
    );
    private static final int MAX_SUBMIT_COLLISION_ATTEMPTS = 8;
    private static final int MAX_DECIMAL_INPUT_LENGTH = 256;
    private static final int MAX_DECIMAL_PRECISION = 128;
    private static final int MAX_DECIMAL_ABSOLUTE_SCALE = 128;

    private final ContractTemplateRepository templateRepository;
    private final ContractTemplateVersionRepository versionRepository;
    private final ContractDocumentRenderPort renderPort;
    private final AsyncJobService jobService;
    private final AsyncJobControlService jobControlService;
    private final AsyncJobRepository jobRepository;
    private final ContractFilePort filePort;
    private final Clock clock;
    private final ObjectMapper objectMapper;

    public ContractTemplatePreviewApplicationService(
            ContractTemplateRepository templateRepository,
            ContractTemplateVersionRepository versionRepository,
            ContractDocumentRenderPort renderPort
    ) {
        this.templateRepository = Objects.requireNonNull(templateRepository, "templateRepository");
        this.versionRepository = Objects.requireNonNull(versionRepository, "versionRepository");
        this.renderPort = Objects.requireNonNull(renderPort, "renderPort");
        this.jobService = null;
        this.jobControlService = null;
        this.jobRepository = null;
        this.filePort = null;
        this.clock = null;
        this.objectMapper = null;
    }

    public ContractTemplatePreviewApplicationService(
            ContractTemplateRepository templateRepository,
            ContractTemplateVersionRepository versionRepository,
            ContractDocumentRenderPort renderPort,
            AsyncJobService jobService,
            AsyncJobControlService jobControlService,
            AsyncJobRepository jobRepository,
            ContractFilePort filePort,
            Clock clock,
            ObjectMapper objectMapper
    ) {
        this.templateRepository = Objects.requireNonNull(templateRepository, "templateRepository");
        this.versionRepository = Objects.requireNonNull(versionRepository, "versionRepository");
        this.renderPort = Objects.requireNonNull(renderPort, "renderPort");
        this.jobService = Objects.requireNonNull(jobService, "jobService");
        this.jobControlService = Objects.requireNonNull(jobControlService, "jobControlService");
        this.jobRepository = Objects.requireNonNull(jobRepository, "jobRepository");
        this.filePort = Objects.requireNonNull(filePort, "filePort");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    public PreviewJobReference submit(
            SecurityContext context,
            Long templateId,
            Long versionId,
            CreateContractTemplatePreviewJobCommand command
    ) {
        requireAsyncDependencies();
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        Long requiredTemplateId = positiveId(templateId, "templateId");
        Long requiredVersionId = positiveId(versionId, "versionId");
        CreateContractTemplatePreviewJobCommand requiredCommand = Objects.requireNonNull(
                command, "command must not be null");
        templateRepository.findById(requiredContext.appId(), requiredTemplateId)
                .orElseThrow(ContractException::templateNotFound);
        ContractTemplateVersion version = versionRepository.findById(requiredContext.appId(), requiredVersionId)
                .filter(value -> value.templateId().equals(requiredTemplateId))
                .orElseThrow(ContractException::templateNotFound);
        if (version.rowVersionNo() != requiredCommand.versionNo()) {
            throw stalePreview();
        }
        renderPort.validateReference(
                requiredContext.appId(),
                requiredCommand.documentTemplateId(),
                requiredCommand.documentRevisionId(),
                requiredCommand.documentMappingId()
        );

        String inputHash = ContractTemplatePreviewDigest.calculate(
                requiredContext.appId(),
                requiredTemplateId,
                requiredVersionId,
                requiredCommand.documentTemplateId(),
                requiredCommand.documentRevisionId(),
                requiredCommand.documentMappingId(),
                requiredCommand.sampleData(),
                requiredCommand.signFields()
        );
        ContractTemplatePreviewJobPayload payload = new ContractTemplatePreviewJobPayload(
                requiredTemplateId.toString(),
                requiredVersionId.toString(),
                requiredCommand.versionNo(),
                requiredCommand.documentTemplateId().toString(),
                requiredCommand.documentRevisionId().toString(),
                requiredCommand.documentMappingId().toString(),
                requiredCommand.sampleData(),
                requiredCommand.signFields(),
                inputHash
        );
        String reuseKey = reuseKey(requiredContext, requiredVersionId, inputHash);
        Map<String, Object> asyncPayload = payload.toAsyncPayload(objectMapper);
        AsyncJob latest = jobRepository.findLatestByBusinessReference(
                requiredContext.tenantId(),
                requiredContext.appId(),
                JOB_TYPE,
                BIZ_TYPE,
                reuseKey
        ).orElse(null);
        for (int collisionAttempt = 0;
                collisionAttempt < MAX_SUBMIT_COLLISION_ATTEMPTS;
                collisionAttempt++) {
            if (latest != null) {
                requireJobIdentity(latest, requiredContext, reuseKey);
                ContractTemplatePreviewJobPayload latestPayload = decodePayload(latest);
                if (layoutEquivalent(payload, latestPayload)) {
                    if (latest.status() == AsyncJobStatus.PENDING
                            || latest.status() == AsyncJobStatus.RUNNING
                            || latest.status() == AsyncJobStatus.WAITING_RETRY) {
                        return new PreviewJobReference(latest.jobId());
                    }
                    if (latest.status() == AsyncJobStatus.FAILED
                            || latest.status() == AsyncJobStatus.TIMEOUT) {
                        try {
                            AsyncJob retried = jobControlService.retry(
                                    requiredContext.tenantId(), requiredContext.appId(), latest.jobId());
                            requireEquivalentJob(
                                    retried, requiredContext, reuseKey, payload);
                            return new PreviewJobReference(retried.jobId());
                        } catch (AsyncJobStateConflictException conflict) {
                            AsyncJob reloaded = jobRepository.findById(
                                            requiredContext.tenantId(),
                                            requiredContext.appId(),
                                            latest.jobId()
                                    ).orElseThrow(ContractTemplatePreviewApplicationService::stalePreview);
                            requireEquivalentJob(
                                    reloaded, requiredContext, reuseKey, payload);
                            if (reloaded.status() == AsyncJobStatus.PENDING
                                    || reloaded.status() == AsyncJobStatus.RUNNING
                                    || reloaded.status() == AsyncJobStatus.WAITING_RETRY) {
                                return new PreviewJobReference(reloaded.jobId());
                            }
                            latest = reloaded;
                            continue;
                        }
                    }
                    if (latest.status() == AsyncJobStatus.SUCCEEDED) {
                        try {
                            SuccessfulResult successful = parseSuccessfulResult(latest, latestPayload);
                            if (freshFile(requiredContext, latest, successful).isPresent()) {
                                return new PreviewJobReference(latest.jobId());
                            }
                        } catch (ContractException exception) {
                            if (!"CONTRACT_TEMPLATE_PREVIEW_STALE".equals(exception.errorCode())) {
                                throw exception;
                            }
                        }
                    }
                }
            }
            String attemptKey = "ctpa-" + sha256(reuseKey + "\n"
                    + (latest == null ? "initial" : latest.jobId()));
            AsyncJob submitted = jobService.submitOrGet(new SubmitAsyncJobCommand(
                    requiredContext.tenantId(),
                    requiredContext.appId(),
                    JOB_TYPE,
                    BIZ_TYPE,
                    reuseKey,
                    asyncPayload,
                    3,
                    attemptKey,
                    AsyncJobTriggerMode.SCHEDULED,
                    0,
                    null
            ), new AsyncJobRequester(
                    requiredContext.actor().actorType(),
                    requiredContext.actor().actorId()
            ));
            requireSubmittedIdentity(submitted, requiredContext, reuseKey, attemptKey);
            if (layoutEquivalent(payload, decodePayload(submitted))) {
                latest = submitted;
            } else {
                latest = jobRepository.findLatestByBusinessReference(
                                requiredContext.tenantId(),
                                requiredContext.appId(),
                                JOB_TYPE,
                                BIZ_TYPE,
                                reuseKey
                        ).orElse(submitted);
            }
        }
        throw stalePreview();
    }

    @Transactional(readOnly = true)
    public ContractTemplatePreviewJobView get(
            SecurityContext context,
            Long templateId,
            Long versionId,
            Long jobId
    ) {
        requireAsyncDependencies();
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        Long requiredJobId = positiveId(jobId, "jobId");
        AsyncJob job = jobRepository.findById(requiredContext.tenantId(), requiredContext.appId(), requiredJobId)
                .orElseThrow(ContractTemplatePreviewApplicationService::stalePreview);
        ValidatedPreview validated = validateJob(
                requiredContext, positiveId(templateId, "templateId"),
                positiveId(versionId, "versionId"), job);
        ContractTemplatePreviewJobPayload payload = validated.payload();
        return switch (job.status()) {
            case PENDING -> activeView(job, payload, ContractTemplatePreviewJobView.Status.PENDING);
            case RUNNING, WAITING_RETRY -> activeView(
                    job, payload, ContractTemplatePreviewJobView.Status.RUNNING);
            case SUCCEEDED -> successfulView(requiredContext, job, payload)
                    .orElseGet(() -> expiredView(requiredContext, job, payload));
            case TIMEOUT -> failedView(job, payload, "CONTRACT_PDF_CONVERSION_TIMEOUT");
            case FAILED -> failedView(job, payload, safeFailureCode(job.lastError()));
            case CANCELLED -> failedView(job, payload, "CONTRACT_PDF_CONVERSION_FAILED");
            case WAITING_INPUT, WAITING_CALLBACK -> failedView(
                    job, payload, "CONTRACT_TEMPLATE_PREVIEW_STALE");
        };
    }

    @Transactional(readOnly = true)
    public SavePreviewProof requireAvailableForSave(
            SecurityContext context,
            Long templateId,
            Long templateVersionId,
            long templateRowVersionNo,
            String previewId
    ) {
        requireAsyncDependencies();
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        if (templateRowVersionNo < 0) {
            throw new IllegalArgumentException("templateRowVersionNo must not be negative");
        }
        String requiredPreviewId = previewId(previewId);
        AsyncJob job = jobRepository.findByIdempotencyKey(io.saasforge.security.ExecutionScope.APP, requiredContext.tenantId(), requiredContext.appId(), requiredPreviewId)
                .orElseThrow(ContractTemplatePreviewApplicationService::expiredPreview);
        ValidatedPreview validated = validateJob(
                requiredContext,
                positiveId(templateId, "templateId"),
                positiveId(templateVersionId, "templateVersionId"),
                job
        );
        if (validated.version().rowVersionNo() != templateRowVersionNo
                || validated.payload().versionNo() != templateRowVersionNo) {
            throw stalePreview();
        }
        if (job.status() != AsyncJobStatus.SUCCEEDED) {
            throw expiredPreview();
        }
        SuccessfulResult result = parseSuccessfulResult(job, validated.payload());
        StoredContractFile stored = freshFile(requiredContext, job, result)
                .orElseThrow(ContractTemplatePreviewApplicationService::expiredPreview);
        Instant expiresAt = earlier(job.finishedAt(), stored.boundAt()).plus(PREVIEW_TTL);
        return new SavePreviewProof(
                requiredContext.tenantId(),
                requiredContext.appId(),
                positiveId(templateId, "templateId"),
                positiveId(templateVersionId, "templateVersionId"),
                templateRowVersionNo,
                job.jobId(),
                job.idempotencyKey(),
                validated.payload().inputHash(),
                result.pdfChecksum(),
                result.pageCount(),
                result.pages().stream().map(page -> new ContractPdfDocument.Page(
                        page.pageNo(), page.width(), page.height(), page.rotation())).toList(),
                reconstructKeywordMatches(validated.payload(), result.keywordMatches()),
                job.finishedAt(),
                stored.boundAt(),
                expiresAt
        );
    }

    public record PreviewJobReference(Long jobId) {
        public PreviewJobReference {
            jobId = positiveId(jobId, "jobId");
        }
    }

    public record SavePreviewProof(
            Long tenantId,
            Long appId,
            Long templateId,
            Long templateVersionId,
            long templateRowVersionNo,
            Long jobId,
            String previewId,
            String inputHash,
            String pdfChecksum,
            int pageCount,
            List<ContractPdfDocument.Page> pages,
            List<ContractPdfDocument.FieldKeywordMatches> keywordMatches,
            Instant finishedAt,
            Instant boundAt,
            Instant expiresAt
    ) {
        public SavePreviewProof {
            tenantId = positiveId(tenantId, "tenantId");
            appId = positiveId(appId, "appId");
            templateId = positiveId(templateId, "templateId");
            templateVersionId = positiveId(templateVersionId, "templateVersionId");
            if (templateRowVersionNo < 0) {
                throw new IllegalArgumentException("templateRowVersionNo must not be negative");
            }
            jobId = positiveId(jobId, "jobId");
            previewId = ContractTemplatePreviewApplicationService.previewId(previewId);
            checksum(inputHash, "inputHash");
            checksum(pdfChecksum, "pdfChecksum");
            pages = List.copyOf(Objects.requireNonNull(pages, "pages must not be null"));
            keywordMatches = List.copyOf(Objects.requireNonNull(
                    keywordMatches, "keywordMatches must not be null"));
            if (pageCount < 1 || pageCount != pages.size()) {
                throw new IllegalArgumentException("pageCount must match pages");
            }
            finishedAt = Objects.requireNonNull(finishedAt, "finishedAt must not be null");
            boundAt = Objects.requireNonNull(boundAt, "boundAt must not be null");
            expiresAt = Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        }

        @Override
        public String toString() {
            return "SavePreviewProof[tenantId=" + tenantId + ", appId=" + appId
                    + ", templateId=" + templateId + ", templateVersionId=" + templateVersionId
                    + ", templateRowVersionNo=" + templateRowVersionNo + ", jobId=" + jobId
                    + ", previewId=" + previewId + ", inputHash=" + inputHash
                    + ", pdfChecksum=" + pdfChecksum + ", pageCount=" + pageCount
                    + ", pages=" + pages + ", keywordMatches=<redacted>, finishedAt=" + finishedAt
                    + ", boundAt=" + boundAt + ", expiresAt=" + expiresAt + "]";
        }
    }

    private ValidatedPreview validateJob(
            SecurityContext context,
            Long templateId,
            Long versionId,
            AsyncJob job
    ) {
        templateRepository.findById(context.appId(), templateId)
                .orElseThrow(ContractTemplatePreviewApplicationService::stalePreview);
        ContractTemplateVersion version = versionRepository.findById(context.appId(), versionId)
                .filter(candidate -> candidate.templateId().equals(templateId))
                .orElseThrow(ContractTemplatePreviewApplicationService::stalePreview);
        ContractTemplatePreviewJobPayload payload;
        try {
            payload = ContractTemplatePreviewJobPayload.fromAsyncPayload(objectMapper, job.payload());
        } catch (RuntimeException exception) {
            throw stalePreview();
        }
        if (!payload.templateId().equals(templateId.toString())
                || !payload.versionId().equals(versionId.toString())
                || payload.versionNo() != version.rowVersionNo()) {
            throw stalePreview();
        }
        String expectedHash = ContractTemplatePreviewDigest.calculate(
                context.appId(),
                templateId,
                versionId,
                Long.valueOf(payload.documentTemplateId()),
                Long.valueOf(payload.documentRevisionId()),
                Long.valueOf(payload.documentMappingId()),
                payload.sampleData(),
                payload.signFields()
        );
        if (!expectedHash.equals(payload.inputHash())) {
            throw stalePreview();
        }
        String reuseKey = reuseKey(context, versionId, payload.inputHash());
        requireJobIdentity(job, context, reuseKey);
        renderPort.validateReference(
                context.appId(),
                Long.valueOf(payload.documentTemplateId()),
                Long.valueOf(payload.documentRevisionId()),
                Long.valueOf(payload.documentMappingId())
        );
        return new ValidatedPreview(version, payload);
    }

    private ContractTemplatePreviewJobView activeView(
            AsyncJob job,
            ContractTemplatePreviewJobPayload payload,
            ContractTemplatePreviewJobView.Status status
    ) {
        return new ContractTemplatePreviewJobView(
                job.jobId(), job.idempotencyKey(), status,
                null, null, null, List.of(), List.of(), List.of(),
                payload.inputHash(), null, null
        );
    }

    private ContractTemplatePreviewJobView failedView(
            AsyncJob job,
            ContractTemplatePreviewJobPayload payload,
            String errorCode
    ) {
        return new ContractTemplatePreviewJobView(
                job.jobId(), job.idempotencyKey(), ContractTemplatePreviewJobView.Status.FAILED,
                null, null, null, List.of(), List.of(), List.of(),
                payload.inputHash(), errorCode, null
        );
    }

    private ContractTemplatePreviewJobView expiredView(
            SecurityContext context,
            AsyncJob job,
            ContractTemplatePreviewJobPayload payload
    ) {
        SuccessfulResult result = parseSuccessfulResult(job, payload);
        Instant evidenceAt = job.finishedAt();
        Optional<StoredContractFile> stored = filePort.findAvailablePreviewFile(
                        context.tenantId(), context.appId(), job.idempotencyKey(), result.fileCode(), Instant.MIN)
                .filter(file -> file.checksumSha256().equals(result.pdfChecksum()));
        if (evidenceAt != null && stored.isPresent()) {
            evidenceAt = earlier(evidenceAt, stored.orElseThrow().boundAt());
        }
        Instant expiresAt = evidenceAt == null ? null : evidenceAt.plus(PREVIEW_TTL);
        return new ContractTemplatePreviewJobView(
                job.jobId(), job.idempotencyKey(), ContractTemplatePreviewJobView.Status.EXPIRED,
                null, null, null, List.of(), List.of(), List.of(),
                payload.inputHash(), "CONTRACT_TEMPLATE_PREVIEW_EXPIRED", expiresAt
        );
    }

    private Optional<ContractTemplatePreviewJobView> successfulView(
            SecurityContext context,
            AsyncJob job,
            ContractTemplatePreviewJobPayload payload
    ) {
        SuccessfulResult result = parseSuccessfulResult(job, payload);
        Optional<StoredContractFile> stored = freshFile(context, job, result);
        if (stored.isEmpty()) {
            return Optional.empty();
        }
        Instant expiresAt = earlier(job.finishedAt(), stored.orElseThrow().boundAt()).plus(PREVIEW_TTL);
        return Optional.of(new ContractTemplatePreviewJobView(
                job.jobId(), job.idempotencyKey(), ContractTemplatePreviewJobView.Status.SUCCEEDED,
                result.fileCode(), result.pdfChecksum(), result.pageCount(), result.pages(),
                result.keywordMatches(), result.resolvedFields(), payload.inputHash(), null, expiresAt
        ));
    }

    private Optional<StoredContractFile> freshFile(
            SecurityContext context,
            AsyncJob job,
            SuccessfulResult result
    ) {
        Instant cutoff = clock.instant().minus(PREVIEW_TTL);
        if (job.finishedAt() == null || !job.finishedAt().isAfter(cutoff)) {
            return Optional.empty();
        }
        return filePort.findAvailablePreviewFile(
                        context.tenantId(), context.appId(), job.idempotencyKey(), result.fileCode(), cutoff)
                .filter(file -> file.checksumSha256().equals(result.pdfChecksum()));
    }

    private SuccessfulResult parseSuccessfulResult(
            AsyncJob job,
            ContractTemplatePreviewJobPayload payload
    ) {
        try {
            Map<String, Object> result = job.resultPayload();
            if (!result.keySet().equals(RESULT_KEYS)) {
                throw stalePreview();
            }
            String resultPreviewId = requireString(result.get("previewId"), "previewId");
            String fileCode = requireText(result.get("fileCode"), "fileCode");
            String pdfChecksum = checksum(
                    requireString(result.get("pdfChecksum"), "pdfChecksum"), "pdfChecksum");
            String inputHash = checksum(requireString(result.get("inputHash"), "inputHash"), "inputHash");
            if (!job.idempotencyKey().equals(resultPreviewId) || !payload.inputHash().equals(inputHash)) {
                throw stalePreview();
            }
            List<ContractTemplatePreviewJobView.PageView> pages = parsePages(result.get("pages"));
            int pageCount = integer(result.get("pageCount"), "pageCount");
            List<ContractTemplatePreviewJobView.KeywordMatchView> keywordMatches =
                    parseKeywordMatches(result.get("keywordMatches"));
            List<ContractTemplatePreviewJobView.ResolvedFieldView> resolvedFields =
                    parseResolvedFields(result.get("resolvedFields"));
            new ContractTemplatePreviewJobView(
                    job.jobId(), job.idempotencyKey(), ContractTemplatePreviewJobView.Status.SUCCEEDED,
                    fileCode, pdfChecksum, pageCount, pages, keywordMatches, resolvedFields,
                    inputHash, null, Instant.EPOCH
            );
            return new SuccessfulResult(
                    fileCode, pdfChecksum, pageCount, pages, keywordMatches, resolvedFields);
        } catch (ContractException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw stalePreview();
        }
    }

    private List<ContractTemplatePreviewJobView.PageView> parsePages(Object value) {
        List<Map<String, Object>> values = mapList(value, "pages", Set.of(
                "pageNo", "width", "height", "rotation"));
        return values.stream().map(page -> new ContractTemplatePreviewJobView.PageView(
                integer(page.get("pageNo"), "pageNo"),
                requireString(page.get("width"), "width"),
                requireString(page.get("height"), "height"),
                integer(page.get("rotation"), "rotation")
        )).toList();
    }

    private List<ContractTemplatePreviewJobView.KeywordMatchView> parseKeywordMatches(Object value) {
        List<Map<String, Object>> values = mapList(value, "keywordMatches", Set.of(
                "fieldKey", "occurrence", "pageNo", "x", "y"));
        return values.stream().map(match -> new ContractTemplatePreviewJobView.KeywordMatchView(
                requireString(match.get("fieldKey"), "fieldKey"),
                integer(match.get("occurrence"), "occurrence"),
                integer(match.get("pageNo"), "pageNo"),
                requireString(match.get("x"), "x"),
                requireString(match.get("y"), "y")
        )).toList();
    }

    private List<ContractTemplatePreviewJobView.ResolvedFieldView> parseResolvedFields(Object value) {
        List<Map<String, Object>> values = mapList(value, "resolvedFields", Set.of(
                "fieldKey", "positionType", "pageNo", "x", "y", "width", "height"));
        return values.stream().map(field -> new ContractTemplatePreviewJobView.ResolvedFieldView(
                requireString(field.get("fieldKey"), "fieldKey"),
                requireString(field.get("positionType"), "positionType"),
                integer(field.get("pageNo"), "pageNo"),
                requireString(field.get("x"), "x"),
                requireString(field.get("y"), "y"),
                requireString(field.get("width"), "width"),
                requireString(field.get("height"), "height")
        )).toList();
    }

    private static List<Map<String, Object>> mapList(
            Object value,
            String name,
            Set<String> keys
    ) {
        if (!(value instanceof List<?> list)) {
            throw stalePreview();
        }
        List<Map<String, Object>> result = new ArrayList<>(list.size());
        for (Object element : list) {
            if (!(element instanceof Map<?, ?> raw)) {
                throw stalePreview();
            }
            Map<String, Object> mapped = new java.util.LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : raw.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw stalePreview();
                }
                mapped.put(key, entry.getValue());
            }
            if (!mapped.keySet().equals(keys)) {
                throw stalePreview();
            }
            result.add(Map.copyOf(mapped));
        }
        return List.copyOf(result);
    }

    private static List<ContractPdfDocument.FieldKeywordMatches> reconstructKeywordMatches(
            ContractTemplatePreviewJobPayload payload,
            List<ContractTemplatePreviewJobView.KeywordMatchView> flattened
    ) {
        List<ContractPdfDocument.FieldKeywordMatches> groups = new ArrayList<>();
        Set<ContractTemplatePreviewJobView.KeywordMatchView> consumed = new HashSet<>();
        payload.signFields().stream()
                .filter(field -> field.positionType() == EsignSignFieldPositionType.KEYWORD)
                .forEach(field -> {
                    List<ContractPdfDocument.KeywordMatch> matches = flattened.stream()
                            .filter(match -> match.fieldKey().equals(field.fieldKey()))
                            .sorted(Comparator.comparingInt(
                                    ContractTemplatePreviewJobView.KeywordMatchView::occurrence))
                            .peek(consumed::add)
                            .map(match -> new ContractPdfDocument.KeywordMatch(
                                    match.occurrence(), match.pageNo(), match.x(), match.y()))
                            .toList();
                    groups.add(new ContractPdfDocument.FieldKeywordMatches(
                            field.fieldKey(), field.keyword(), matches));
                });
        if (consumed.size() != flattened.size()) {
            throw stalePreview();
        }
        return List.copyOf(groups);
    }

    private static int integer(Object value, String name) {
        if (!(value instanceof Number number)) {
            throw stalePreview();
        }
        try {
            return new BigDecimal(number.toString()).intValueExact();
        } catch (ArithmeticException | NumberFormatException exception) {
            throw stalePreview();
        }
    }

    private static String requireString(Object value, String name) {
        if (!(value instanceof String text)) {
            throw stalePreview();
        }
        return text;
    }

    private static String requireText(Object value, String name) {
        String text = requireString(value, name);
        if (text.isBlank()) {
            throw stalePreview();
        }
        return text;
    }

    private static String checksum(String value, String name) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw stalePreview();
        }
        return value;
    }

    private static String previewId(String value) {
        if (value == null || !value.matches("ctpa-[0-9a-f]{64}")) {
            throw stalePreview();
        }
        return value;
    }

    private static String safeFailureCode(String errorCode) {
        return ContractTemplatePreviewJobView.isSafeErrorCode(errorCode)
                ? errorCode : "CONTRACT_PDF_CONVERSION_FAILED";
    }

    private static Instant earlier(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }

    private static String reuseKey(
            SecurityContext context,
            Long versionId,
            String inputHash
    ) {
        return "ctpr-" + sha256(context.tenantId() + "\n" + context.appId()
                + "\n" + versionId + "\n" + inputHash);
    }

    private record ValidatedPreview(
            ContractTemplateVersion version,
            ContractTemplatePreviewJobPayload payload
    ) { }

    private record SuccessfulResult(
            String fileCode,
            String pdfChecksum,
            int pageCount,
            List<ContractTemplatePreviewJobView.PageView> pages,
            List<ContractTemplatePreviewJobView.KeywordMatchView> keywordMatches,
            List<ContractTemplatePreviewJobView.ResolvedFieldView> resolvedFields
    ) { }

    private ContractTemplatePreviewJobPayload decodePayload(AsyncJob job) {
        try {
            return ContractTemplatePreviewJobPayload.fromAsyncPayload(objectMapper, job.payload());
        } catch (RuntimeException exception) {
            throw stalePreview();
        }
    }

    private void requireEquivalentJob(
            AsyncJob job,
            SecurityContext context,
            String reuseKey,
            ContractTemplatePreviewJobPayload expected
    ) {
        requireJobIdentity(job, context, reuseKey);
        if (!layoutEquivalent(expected, decodePayload(job))) {
            throw stalePreview();
        }
    }

    private static boolean layoutEquivalent(
            ContractTemplatePreviewJobPayload expected,
            ContractTemplatePreviewJobPayload actual
    ) {
        if (!expected.templateId().equals(actual.templateId())
                || !expected.versionId().equals(actual.versionId())
                || expected.versionNo() != actual.versionNo()
                || !expected.documentTemplateId().equals(actual.documentTemplateId())
                || !expected.documentRevisionId().equals(actual.documentRevisionId())
                || !expected.documentMappingId().equals(actual.documentMappingId())
                || !expected.inputHash().equals(actual.inputHash())
                || !sampleIdentity(expected.sampleData()).equals(sampleIdentity(actual.sampleData()))
                || expected.signFields().size() != actual.signFields().size()) {
            return false;
        }
        for (int index = 0; index < expected.signFields().size(); index++) {
            if (!layoutField(expected.signFields().get(index))
                    .equals(layoutField(actual.signFields().get(index)))) {
                return false;
            }
        }
        return true;
    }

    private static String sampleIdentity(Map<String, Object> sampleData) {
        return ContractTemplatePreviewDigest.calculate(
                1L, 1L, 1L, 1L, 1L, 1L, sampleData, List.of());
    }

    private static LayoutField layoutField(
            io.saasforge.contract.domain.ContractSignFieldDefinition field
    ) {
        if (field.positionType() == EsignSignFieldPositionType.COORDINATE) {
            return new LayoutField(
                    field.fieldKey(), field.positionType().name(), field.pageNo(),
                    canonicalDecimal(field.x()), canonicalDecimal(field.y()),
                    field.coordinateOrigin() == null ? null : field.coordinateOrigin().name(),
                    null, null, null, null,
                    canonicalDecimal(field.width()), canonicalDecimal(field.height())
            );
        }
        return new LayoutField(
                field.fieldKey(), field.positionType().name(), null,
                null, null, null, field.keyword(),
                canonicalOptionalDecimal(field.keywordOffsetX()),
                canonicalOptionalDecimal(field.keywordOffsetY()),
                field.keywordOccurrence(),
                canonicalDecimal(field.width()), canonicalDecimal(field.height())
        );
    }

    private static String canonicalOptionalDecimal(String value) {
        return value == null || value.isBlank() ? null : canonicalDecimal(value);
    }

    private static String canonicalDecimal(String value) {
        if (value == null || value.isBlank() || value.length() > MAX_DECIMAL_INPUT_LENGTH) {
            throw stalePreview();
        }
        try {
            BigDecimal decimal = boundedDecimal(new BigDecimal(value));
            if (decimal.signum() == 0) {
                return "0";
            }
            return boundedDecimal(decimal.stripTrailingZeros()).toPlainString();
        } catch (NumberFormatException exception) {
            throw stalePreview();
        }
    }

    private static BigDecimal boundedDecimal(BigDecimal value) {
        int scale = value.scale();
        int precision = value.precision();
        long exponent = (long) precision - scale - 1L;
        if (scale < -MAX_DECIMAL_ABSOLUTE_SCALE
                || scale > MAX_DECIMAL_ABSOLUTE_SCALE
                || precision > MAX_DECIMAL_PRECISION
                || exponent < -MAX_DECIMAL_ABSOLUTE_SCALE
                || exponent > MAX_DECIMAL_ABSOLUTE_SCALE) {
            throw stalePreview();
        }
        return value;
    }

    private record LayoutField(
            String fieldKey,
            String positionType,
            Integer pageNo,
            String x,
            String y,
            String coordinateOrigin,
            String keyword,
            String keywordOffsetX,
            String keywordOffsetY,
            Integer keywordOccurrence,
            String width,
            String height
    ) { }

    private static void requireSubmittedIdentity(
            AsyncJob job,
            SecurityContext context,
            String reuseKey,
            String attemptKey
    ) {
        if (job == null
                || !job.tenantId().equals(context.tenantId())
                || !job.sourceAppId().equals(context.appId())
                || !JOB_TYPE.equals(job.jobType())
                || !BIZ_TYPE.equals(job.bizType())
                || !reuseKey.equals(job.bizId())
                || !attemptKey.equals(job.idempotencyKey())) {
            throw stalePreview();
        }
    }

    private static void requireJobIdentity(
            AsyncJob job,
            SecurityContext context,
            String reuseKey
    ) {
        if (!job.tenantId().equals(context.tenantId())
                || !job.sourceAppId().equals(context.appId())
                || !JOB_TYPE.equals(job.jobType())
                || !BIZ_TYPE.equals(job.bizType())
                || !reuseKey.equals(job.bizId())
                || job.idempotencyKey() == null
                || !job.idempotencyKey().matches("ctpa-[0-9a-f]{64}")) {
            throw stalePreview();
        }
    }

    private void requireAsyncDependencies() {
        if (jobService == null || jobControlService == null || jobRepository == null
                || filePort == null || clock == null || objectMapper == null) {
            throw new IllegalStateException("asynchronous contract preview is not configured");
        }
    }

    private static Long positiveId(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static ContractException stalePreview() {
        return new ContractException(
                ErrorType.CONFLICT,
                "CONTRACT_TEMPLATE_PREVIEW_STALE",
                "contract template preview is stale"
        );
    }

    private static ContractException expiredPreview() {
        return new ContractException(
                ErrorType.CONFLICT,
                "CONTRACT_TEMPLATE_PREVIEW_EXPIRED",
                "contract template preview has expired"
        );
    }

    private static String sha256(String value) {
        return Sha256Digests.bytes(value.getBytes(StandardCharsets.UTF_8));
    }
}
