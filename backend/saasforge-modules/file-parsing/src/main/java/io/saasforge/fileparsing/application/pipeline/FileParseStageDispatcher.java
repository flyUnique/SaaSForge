package io.saasforge.fileparsing.application.pipeline;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.port.AsyncJobWritebackUseCase;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileUploadUrl;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.IssueInternalFileUploadUrlCommand;
import io.saasforge.fileparsing.adapter.managedfunction.FileParseFunctionDefinitionProvider;
import io.saasforge.fileparsing.adapter.managedfunction.FileParseStageEnvelopeCodec;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseResourceProfile;
import io.saasforge.fileparsing.core.stage.FileParseRemoteDispatchStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseRemoteDispatchStorageProof.Attempt;
import io.saasforge.fileparsing.core.stage.FileParseRemoteStageErrorSanitizer;
import io.saasforge.fileparsing.core.stage.FileParseSafeError;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.FileParseOutputUpload;
import io.saasforge.fileparsing.core.stage.StageCompletion;
import io.saasforge.fileparsing.core.stage.StageInputArtifactRef;
import io.saasforge.fileparsing.core.stage.StageInvocation;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.domain.ExecutionStatus;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.security.AppContextResolver;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class FileParseStageDispatcher {

    private static final String FILE_PARSE_REQUEST = "FILE_PARSE_REQUEST";
    private static final Duration UPLOAD_URL_TTL = Duration.ofMinutes(5);
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private static final int DEFAULT_MAXIMUM_PAGES = 20;
    private static final int DEFAULT_MAXIMUM_ARTIFACTS = 64;
    private static final long DEFAULT_MAXIMUM_BYTES = 20L * 1024L * 1024L;
    private static final long DEFAULT_TIMEOUT_SECONDS = 300L;

    private final FileParseStageReceiptRepository receiptRepository;
    private final FileApplicationService fileApplicationService;
    private final InternalArtifactApplicationService internalArtifacts;
    private final ManagedFunctionService managedFunctions;
    private final AsyncJobWritebackUseCase writebackUseCase;
    private final FileParseStageEnvelopeCodec codec;
    private final Clock clock;
    private final AppContextResolver appContextResolver;
    private final FileParseRemoteDispatchPublication publication;

    public FileParseStageDispatcher(
            FileParseStageReceiptRepository receiptRepository,
            FileApplicationService fileApplicationService,
            InternalArtifactApplicationService internalArtifacts,
            ManagedFunctionService managedFunctions,
            AsyncJobWritebackUseCase writebackUseCase,
            FileParseStageEnvelopeCodec codec,
            Clock clock,
            AppContextResolver appContextResolver,
            FileParseRemoteDispatchPublication publication
    ) {
        this.receiptRepository = Objects.requireNonNull(receiptRepository, "receiptRepository must not be null");
        this.fileApplicationService = Objects.requireNonNull(
                fileApplicationService,
                "fileApplicationService must not be null"
        );
        this.internalArtifacts = Objects.requireNonNull(internalArtifacts, "internalArtifacts must not be null");
        this.managedFunctions = Objects.requireNonNull(managedFunctions, "managedFunctions must not be null");
        this.writebackUseCase = Objects.requireNonNull(writebackUseCase, "writebackUseCase must not be null");
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
        this.publication = Objects.requireNonNull(publication, "publication must not be null");
    }

    public FileParseStageDispatchResult dispatchReceipt(AsyncJob job, FileParseRemoteStageDispatchJobPayload payload) {
        Long tenantId = job.tenantId();
        Long sourceAppId = job.sourceAppId();
        Objects.requireNonNull(payload, "payload must not be null");
        Long receiptId = payload.receiptId();
        var existing = receiptRepository.findById(tenantId, sourceAppId, receiptId)
                .orElseThrow(() -> new IllegalStateException("file parse stage receipt does not exist"));
        payload.requireReceipt(existing, tenantId, sourceAppId);
        FileParseStageReceiptSnapshot receipt = receiptRepository.claimDispatchPendingById(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null"),
                        Objects.requireNonNull(receiptId, "receiptId must not be null")
                )
                .orElse(null);
        if (receipt == null) {
            return receiptRepository.findById(tenantId, sourceAppId, receiptId)
                    .map(this::skipOrRetryUnclaimableReceipt)
                    .orElseThrow(() -> new IllegalStateException("file parse stage receipt does not exist"));
        }
        payload.requireReceipt(receipt, tenantId, sourceAppId);
        Attempt attempt = Attempt.capture(job, receipt.asyncJobId(), receipt.requestId(), receipt.receiptId(), receipt.versionNo());
        if (attempt == null)
            throw new IllegalStateException("Current remote dispatch owner is required");
        return dispatchOne(receipt, attempt);
    }

    private FileParseStageDispatchResult skipOrRetryUnclaimableReceipt(FileParseStageReceiptSnapshot existing) {
        if (existing.status() == FileParseStageReceiptStatus.DISPATCH_PENDING) {
            throw new IllegalStateException("file parse stage receipt is not claimable for dispatch");
        }
        return FileParseStageDispatchResult.skipped(
                existing.receiptId(),
                existing.status()
        );
    }

    private FileParseStageDispatchResult dispatchOne(FileParseStageReceiptSnapshot receipt, Attempt attempt) {
        Instant now = clock.instant();
        Map<String, Long> signedBindings = new LinkedHashMap<>();
        StageInvocation invocation = stageInvocation(receipt, attempt, now, signedBindings);
        var command = new ManagedFunctionInvokeCommand(
                functionCode(receipt.stageCode()),
                InvocationMode.ASYNC,
                codec.encodeInvocation(invocation),
                receipt.invocationCode(),
                receipt.asyncJobId().toString(),
                receipt.tenantId().toString(),
                receipt.sourceAppId().toString(),
                null
        );
        ManagedFunctionInvokeResult result = managedFunctions.invokeOwnedAsync(command, new FileParseRemoteDispatchPublication.PublicationProof(attempt, invocation, signedBindings));
        String providerRequestId = result.runtimeRequestId();
        if (providerRequestId != null && providerRequestId.isBlank()) {
            providerRequestId = null;
        }
        Map<String, Object> providerMetrics = providerRequestId == null ? Map.of() : Map.of("providerRequestId", providerRequestId);
        if (result.executionStatus() == ExecutionStatus.ACCEPTED) {
            publication.record(attempt, false, providerRequestId);
            return FileParseStageDispatchResult.dispatched(
                    receipt.receiptId(),
                    FileParseStageReceiptStatus.WAITING_CALLBACK,
                    providerMetrics
            );
        }
        if (result.executionStatus() == ExecutionStatus.FAILED
                && result.error() != null
                && "ACCEPTANCE_UNKNOWN".equals(result.error().code())
                && result.error().retryable()) {
            publication.record(attempt, true, providerRequestId);
            Map<String, Object> safeMetrics = new LinkedHashMap<>(providerMetrics);
            safeMetrics.put("acceptanceUnknown", true);
            safeMetrics.put("errorCode", result.error().code());
            return FileParseStageDispatchResult.dispatched(
                    receipt.receiptId(),
                    FileParseStageReceiptStatus.WAITING_CALLBACK,
                    safeMetrics
            );
        }
        Map<String, Object> safeMetrics = dispatchRejected(receipt, result, now);
        return FileParseStageDispatchResult.dispatched(
                receipt.receiptId(),
                FileParseStageReceiptStatus.FAILED,
                safeMetrics
        );
    }

    private StageInvocation stageInvocation(FileParseStageReceiptSnapshot receipt, Attempt attempt, Instant now, Map<String, Long> signedBindings) {
        Map<String, Object> safeParameters = safeParameters(receipt);
        Instant deadline = invocationDeadline(receipt.callbackDeadline(), now, safeParameters);
        return new StageInvocation(
                FileParseStageEnvelopeCodec.CONTRACT_VERSION,
                receipt.tenantId(),
                receipt.sourceAppId(),
                receipt.requestId(),
                receipt.asyncJobId(),
                receipt.jobAttempt(),
                receipt.stageCode(),
                receipt.stageOrder(),
                receipt.stageAttempt(),
                receipt.invocationCode(),
                receipt.processorCode(),
                receipt.processorVersion(),
                receipt.inputDigest(),
                now,
                deadline,
                resourceProfile(safeParameters, now, deadline),
                safeParameters,
                inputArtifacts(receipt, attempt, deadline, signedBindings),
                outputUploads(receipt, attempt, deadline, signedBindings),
                writebackContract()
        );
    }

    private static Instant invocationDeadline(
            Instant callbackDeadline,
            Instant now,
            Map<String, Object> safeParameters
    ) {
        Instant maximumDeadline = now.plus(UPLOAD_URL_TTL);
        Instant configuredDeadline = now.plusSeconds(timeoutSeconds(safeParameters));
        if (configuredDeadline.isBefore(maximumDeadline)) {
            maximumDeadline = configuredDeadline;
        }
        if (callbackDeadline == null || callbackDeadline.isAfter(maximumDeadline)) {
            return maximumDeadline;
        }
        return callbackDeadline;
    }

    private List<StageInputArtifactRef> inputArtifacts(FileParseStageReceiptSnapshot receipt, Attempt attempt, Instant deadline, Map<String, Long> signedBindings) {
        return orderedObjectRefs(receipt.inputArtifactRefs()).stream()
                .map(ref -> inputArtifact(receipt, attempt, deadline, ref, signedBindings))
                .toList();
    }

    private StageInputArtifactRef inputArtifact(FileParseStageReceiptSnapshot receipt, Attempt attempt, Instant deadline,
            Map<String, Object> ref, Map<String, Long> signedBindings) {
        String fileCode = requiredText(ref, "fileCode");
        String contentType = requiredText(ref, "contentType").toLowerCase(Locale.ROOT);
        String artifactRole = requiredText(ref, "artifactRole");
        InternalFileProcessingUrl processingUrl = fileApplicationService.createInternalProcessingUrl(
                new CreateInternalFileProcessingUrlCommand(
                        receipt.tenantId(),
                        fileCode,
                        "file-parse-stage-" + lowerStage(receipt.stageCode()),
                        Set.of(contentType),
                        new ExpectedFileBinding(FILE_PARSE_REQUEST, receipt.requestId().toString(), artifactRole),
                        deadline
                ),
                new InternalFileExecutionContext(
                        appContextResolver.requireAppContext(receipt.sourceAppId()),
                        attempt.reference(), new FileParseRemoteDispatchStorageProof(attempt, fileCode, artifactRole, null)
                )
        );
        signedBindings.put(fileCode, processingUrl.bindingId());
        return new StageInputArtifactRef(
                fileCode,
                artifactRole,
                requiredText(ref, "safeFilename"),
                contentType,
                requiredLong(ref, "sizeBytes"),
                requiredText(ref, "checksumSha256").toLowerCase(Locale.ROOT),
                processingUrl.url(),
                Map.of(),
                processingUrl.expiresAt()
        );
    }

    private List<FileParseOutputUpload> outputUploads(FileParseStageReceiptSnapshot receipt, Attempt attempt, Instant deadline, Map<String, Long> signedBindings) {
        return orderedObjectRefs(receipt.outputArtifactRefs()).stream()
                .map(ref -> outputUpload(receipt, attempt, deadline, ref, signedBindings))
                .toList();
    }

    private FileParseOutputUpload outputUpload(FileParseStageReceiptSnapshot receipt, Attempt attempt, Instant deadline,
            Map<String, Object> ref, Map<String, Long> signedBindings) {
        List<String> allowedContentTypes = stringList(ref.get("allowedContentTypes"), "allowedContentTypes");
        String contentType = allowedContentTypes.getFirst();
        String fileCode = requiredText(ref, "fileCode");
        String artifactRole = requiredText(ref, "artifactRole");
        String slotCode = optionalText(ref, "slotCode", defaultSlotCode(artifactRole));
        InternalFileUploadUrl uploadUrl = internalArtifacts.issueUploadUrl(
                new IssueInternalFileUploadUrlCommand(
                        receipt.tenantId(),
                        receipt.sourceAppId(),
                        fileCode,
                        contentType,
                        UPLOAD_URL_TTL, deadline,
                        attempt.reference(), "file-parse-stage-output-" + lowerStage(receipt.stageCode()),
                        new FileParseRemoteDispatchStorageProof(attempt, fileCode, artifactRole, slotCode)
                )
        );
        signedBindings.put(fileCode, uploadUrl.bindingId());
        return new FileParseOutputUpload(
                fileCode,
                artifactRole,
                uploadUrl.uploadUrl(),
                uploadUrl.uploadMethod(),
                uploadUrl.headers(),
                allowedContentTypes,
                requiredLong(ref, "maximumBytes"),
                optionalBoolean(ref, "required", true),
                slotCode,
                uploadUrl.expiresAt()
        );
    }

    private Map<String, Object> dispatchRejected(
            FileParseStageReceiptSnapshot receipt,
            ManagedFunctionInvokeResult result,
            Instant now
    ) {
        FileParseSafeError safeError = result.error() == null
                ? FileParseRemoteStageErrorSanitizer.invocationRejected(null, false)
                : FileParseRemoteStageErrorSanitizer.invocationRejected(
                result.error().code(),
                result.error().retryable()
        );
        Map<String, Object> safeMetrics = FileParseRemoteStageErrorSanitizer.failureMetrics(safeError);
        StageCompletion completion = StageCompletion.failed(
                receipt.invocationCode(),
                receipt.requestId(),
                receipt.stageCode(),
                receipt.stageAttempt(),
                safeError,
                safeMetrics
        );
        Map<String, Object> payload = codec.encodeCompletion(completion);
        writebackUseCase.writeResult(new AsyncJobWritebackCommand(
                new AsyncJobWritebackContext(
                        receipt.tenantId(),
                        receipt.sourceAppId(),
                        receipt.asyncJobId(),
                        receipt.jobAttempt(),
                        receipt.invocationCode(),
                        Set.of(AsyncJobWritebackOperation.RESULT),
                        now.minusSeconds(1),
                        receipt.callbackDeadline() == null ? now.plus(Duration.ofMinutes(5)) : receipt.callbackDeadline(),
                        "file-parse-dispatch"
                ),
                payload,
                digest(payload),
                now
        ));
        return safeMetrics;
    }

    private static Map<String, Object> writebackContract() {
        return Map.of(
                "progress",
                Map.of("operation", "PROGRESS", "method", "PATCH", "path", "/progress"),
                "stepResult",
                Map.of("operation", "STEP_RESULT", "method", "PUT", "path", "/steps/{stepName}/result"),
                "completion",
                Map.of("operation", "RESULT", "method", "PUT", "path", "/result")
        );
    }

    private static FileParseResourceProfile resourceProfile(
            Map<String, Object> safeParameters,
            Instant issuedAt,
            Instant deadlineAt
    ) {
        long timeoutSeconds = Math.max(1L, Duration.between(issuedAt, deadlineAt).getSeconds());
        return new FileParseResourceProfile(
                cappedInt(safeParameters, "maximumPages", DEFAULT_MAXIMUM_PAGES),
                cappedInt(safeParameters, "maximumArtifacts", DEFAULT_MAXIMUM_ARTIFACTS),
                cappedLong(safeParameters, "maximumBytes", DEFAULT_MAXIMUM_BYTES),
                Math.min(timeoutSeconds, DEFAULT_TIMEOUT_SECONDS)
        );
    }

    private static long timeoutSeconds(Map<String, Object> safeParameters) {
        return cappedLong(safeParameters, "timeoutSeconds", DEFAULT_TIMEOUT_SECONDS);
    }

    private static int cappedInt(Map<String, Object> safeParameters, String key, int fallback) {
        Object value = safeParameters.get(key);
        if (value == null || value.toString().isBlank()) {
            return fallback;
        }
        return (int) Math.min(fallback, Math.max(1L, requiredLongValue(value, key)));
    }

    private static long cappedLong(Map<String, Object> safeParameters, String key, long fallback) {
        Object value = safeParameters.get(key);
        if (value == null || value.toString().isBlank()) {
            return fallback;
        }
        return Math.min(fallback, Math.max(1L, requiredLongValue(value, key)));
    }

    private static long requiredLongValue(Object value, String fieldName) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Long.parseLong(text);
        }
        throw new IllegalStateException("file parse safe parameter " + fieldName + " must be a number");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> safeParameters(FileParseStageReceiptSnapshot receipt) {
        Object value = receipt.safeMetrics().get("safeParameters");
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalStateException("file parse stage safeParameters is invalid");
        }
        return Map.copyOf((Map<String, Object>) map);
    }

    private static List<Map<String, Object>> orderedObjectRefs(Map<String, Object> refs) {
        List<Map<String, Object>> ordered = new ArrayList<>();
        refs.entrySet().stream()
                .sorted(Comparator.comparing(Map.Entry::getKey))
                .forEach(entry -> ordered.add(objectMap(entry.getValue(), entry.getKey())));
        return List.copyOf(ordered);
    }

    private static Map<String, Object> objectMap(Object value, String fieldName) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalStateException(fieldName + " must be an object");
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key) || key.isBlank()) {
                throw new IllegalStateException(fieldName + " contains invalid field");
            }
            copy.put(key, entry.getValue());
        }
        return Map.copyOf(copy);
    }

    private static String requiredText(Map<String, Object> map, String fieldName) {
        Object value = map.get(fieldName);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalStateException(fieldName + " must not be blank");
        }
        return value.toString();
    }

    private static long requiredLong(Map<String, Object> map, String fieldName) {
        Object value = map.get(fieldName);
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Long.parseLong(text);
        }
        throw new IllegalStateException(fieldName + " must be a number");
    }

    private static boolean optionalBoolean(Map<String, Object> map, String fieldName, boolean fallback) {
        Object value = map.get(fieldName);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        throw new IllegalStateException(fieldName + " must be boolean");
    }

    private static String optionalText(Map<String, Object> map, String fieldName, String fallback) {
        Object value = map.get(fieldName);
        if (value == null || value.toString().isBlank()) {
            return fallback;
        }
        return value.toString();
    }

    private static List<String> stringList(Object value, String fieldName) {
        if (!(value instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalStateException(fieldName + " must be a non-empty array");
        }
        return list.stream()
                .map(item -> {
                    if (item == null || item.toString().isBlank()) {
                        throw new IllegalStateException(fieldName + " contains blank item");
                    }
                    return item.toString().toLowerCase(Locale.ROOT);
                })
                .toList();
    }

    static String functionCode(FileParseStageCode stageCode) {
        return switch (stageCode) {
            case PREPROCESS -> FileParseFunctionDefinitionProvider.DOCUMENT_PREPROCESS_FUNCTION_CODE;
            case EXTRACT -> FileParseFunctionDefinitionProvider.DOCUMENT_EXTRACT_FUNCTION_CODE;
            default -> throw new IllegalStateException("stage does not support managed function dispatch: " + stageCode);
        };
    }

    private static String digest(Map<String, Object> payload) {
        return "sha256:" + CanonicalJson.sha256Hex(OBJECT_MAPPER.valueToTree(payload));
    }

    private static String lowerStage(FileParseStageCode stageCode) {
        return stageCode.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static String defaultSlotCode(String artifactRole) {
        return artifactRole.toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
