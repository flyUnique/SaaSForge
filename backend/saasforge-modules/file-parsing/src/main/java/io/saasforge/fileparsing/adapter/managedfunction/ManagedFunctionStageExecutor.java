package io.saasforge.fileparsing.adapter.managedfunction;

import io.saasforge.file.application.CreateInternalFileUploadCommand;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileUploadUrl;
import io.saasforge.file.application.InternalFileUploadResult;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.file.application.IssueInternalFileUploadUrlCommand;
import io.saasforge.fileparsing.adapter.file.FileParseNativeFileExecution;
import io.saasforge.fileparsing.adapter.file.FileParseRemoteArtifactFinalizer;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseResourceProfile;
import io.saasforge.fileparsing.core.stage.FileParseRemoteStageErrorSanitizer;
import io.saasforge.fileparsing.core.stage.FileParseSafeError;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageCompletionArtifacts;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.stage.FileParseStageOutputArtifactPolicy;
import io.saasforge.fileparsing.core.stage.FileParseOutputUpload;
import io.saasforge.fileparsing.core.stage.StageCompletion;
import io.saasforge.fileparsing.core.stage.StageInputArtifactRef;
import io.saasforge.fileparsing.core.stage.StageInvocation;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.ManagedFunctionStageExecutionContext;
import io.saasforge.fileparsing.port.ManagedFunctionStageExecutorPort;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.domain.ExecutionStatus;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.security.AppContextResolver;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class ManagedFunctionStageExecutor implements ManagedFunctionStageExecutorPort {

    private static final String FILE_PARSE_REQUEST = "FILE_PARSE_REQUEST";
    private static final Duration UPLOAD_TTL = Duration.ofMinutes(10);
    private static final Duration UPLOAD_URL_TTL = Duration.ofMinutes(5);
    private static final int DEFAULT_MAXIMUM_PAGES = 20;
    private static final int DEFAULT_MAXIMUM_ARTIFACTS = 64;
    private static final long DEFAULT_MAXIMUM_BYTES = 20L * 1024L * 1024L;
    private static final long DEFAULT_TIMEOUT_SECONDS = 300L;

    private final FileApplicationService fileApplicationService;
    private final InternalArtifactApplicationService internalArtifacts;
    private final ManagedFunctionService managedFunctions;
    private final FileParseStageEnvelopeCodec codec;
    private final FileParseRemoteArtifactFinalizer artifactFinalizer;
    private final Clock clock;
    private final AppContextResolver appContextResolver;

    public ManagedFunctionStageExecutor(
            FileApplicationService fileApplicationService,
            InternalArtifactApplicationService internalArtifacts,
            ManagedFunctionService managedFunctions,
            FileParseStageEnvelopeCodec codec,
            FileParseRemoteArtifactFinalizer artifactFinalizer,
            Clock clock,
            AppContextResolver appContextResolver
    ) {
        this.fileApplicationService = Objects.requireNonNull(
                fileApplicationService,
                "fileApplicationService must not be null"
        );
        this.internalArtifacts = Objects.requireNonNull(internalArtifacts, "internalArtifacts must not be null");
        this.managedFunctions = Objects.requireNonNull(managedFunctions, "managedFunctions must not be null");
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
        this.artifactFinalizer = Objects.requireNonNull(artifactFinalizer, "artifactFinalizer must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
    }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        throw new IllegalStateException("managed-function stage executor requires stage execution context");
    }

    @Override
    public FileParseProcessorResult execute(ManagedFunctionStageExecutionContext context) {
        Objects.requireNonNull(context, "context must not be null");
        Instant now = clock.instant();
        String functionCode = functionCode(context);
        long timeoutSeconds = timeoutSeconds(context.safeParameters());
        FileParseResourceProfile resourceProfile = resourceProfile(context.safeParameters(), timeoutSeconds);
        List<PreparedOutputUpload> uploads = createOutputUploads(context, resourceProfile);
        StageInvocation invocation = stageInvocation(context, uploads, now, resourceProfile, timeoutSeconds);
        ManagedFunctionInvokeResult result = managedFunctions.invoke(new ManagedFunctionInvokeCommand(
                functionCode,
                InvocationMode.SYNC,
                codec.encodeInvocation(invocation),
                invocation.invocationCode(),
                context.jobId().toString(),
                context.processorContext().tenantId().toString(),
                context.processorContext().sourceAppId().toString(),
                null
        ));
        return toProcessorResult(context, uploads, result);
    }

    private StageInvocation stageInvocation(
            ManagedFunctionStageExecutionContext context,
            List<PreparedOutputUpload> uploads,
            Instant issuedAt,
            FileParseResourceProfile resourceProfile,
            long timeoutSeconds
    ) {
        Instant deadlineAt = issuedAt.plusSeconds(timeoutSeconds);
        return new StageInvocation(
                FileParseStageEnvelopeCodec.CONTRACT_VERSION,
                context.processorContext().tenantId(),
                context.processorContext().sourceAppId(),
                context.processorContext().requestId(),
                context.jobId(),
                context.jobAttempt(),
                context.processorContext().stageCode(),
                context.stageOrder(),
                context.stageAttempt(),
                invocationCode(context),
                context.processorCode(),
                context.processorVersion(),
                context.inputDigest(),
                issuedAt,
                deadlineAt,
                resourceProfile,
                safeParametersWithoutInvocationMode(context.safeParameters()),
                inputArtifacts(context, deadlineAt),
                uploads.stream()
                        .map(upload -> outputUpload(context.processorContext().tenantId(), context.processorContext().sourceAppId(), upload, "async-job:" + context.jobId() + ":attempt:" + context.jobAttempt()))
                        .toList(),
                Map.of()
        );
    }

    private List<StageInputArtifactRef> inputArtifacts(ManagedFunctionStageExecutionContext context, Instant deadline) {
        Object declared = context.processorContext().safeInputs().get("inputArtifacts");
        if (declared instanceof List<?> list && !list.isEmpty()) {
            return list.stream()
                    .map(item -> inputArtifact(context, objectMap(item, "inputArtifact"), deadline))
                    .toList();
        }
        return List.of(inputArtifact(context, context.processorContext().safeInputs(), deadline));
    }

    private StageInputArtifactRef inputArtifact(
            ManagedFunctionStageExecutionContext context,
            Map<String, Object> inputs,
            Instant deadline
    ) {
        String fileCode = requiredText(firstPresent(inputs, "inputFileCode", "fileCode"), "inputFileCode");
        String contentType = requiredText(
                firstPresent(inputs, "inputContentType", "contentType"),
                "inputContentType"
        ).toLowerCase(Locale.ROOT);
        String artifactRole = requiredText(
                firstPresent(inputs, "inputArtifactRole", "artifactRole"),
                "inputArtifactRole"
        );
        InternalFileProcessingUrl processingUrl = fileApplicationService.createInternalProcessingUrl(
                new CreateInternalFileProcessingUrlCommand(
                        context.processorContext().tenantId(),
                        fileCode,
                        "file-parse-stage-" + lowerStage(context.processorContext().stageCode()),
                        Set.of(contentType),
                        new ExpectedFileBinding(
                                FILE_PARSE_REQUEST,
                                context.processorContext().requestId().toString(),
                                artifactRole
                        ),
                        context.processorContext().storageProof() == null ? null : deadline
                ),
                FileParseNativeFileExecution.of(
                        appContextResolver.requireAppContext(context.processorContext().sourceAppId()),
                        FILE_PARSE_REQUEST + ":" + context.processorContext().requestId()
                                + ":file-parse-stage-" + lowerStage(context.processorContext().stageCode()),
                        context.processorContext().storageProof(), fileCode, artifactRole, FileParseStorageProof.Access.MANAGED_FUNCTION_INPUT
                )
        );
        return new StageInputArtifactRef(
                fileCode,
                artifactRole,
                requiredText(firstPresent(inputs, "inputFilename", "safeFilename"), "inputFilename"),
                contentType,
                requiredLong(firstPresent(inputs, "inputSizeBytes", "sizeBytes"), "inputSizeBytes"),
                requiredText(
                        firstPresent(inputs, "inputChecksumSha256", "checksumSha256"),
                        "inputChecksumSha256"
                ).toLowerCase(Locale.ROOT),
                processingUrl.url(),
                Map.of(),
                processingUrl.expiresAt()
        );
    }

    private List<PreparedOutputUpload> createOutputUploads(
            ManagedFunctionStageExecutionContext context,
            FileParseResourceProfile resourceProfile
    ) {
        return FileParseStageOutputArtifactPolicy.expandWithinResourceProfile(outputPolicies(context), resourceProfile)
                .stream()
                .map(slot -> createOutputUpload(context, slot.policy(), slot.slot(), slot.slotCode()))
                .toList();
    }

    private static List<FileParseStageOutputArtifactPolicy> outputPolicies(ManagedFunctionStageExecutionContext context) {
        Set<FileParseArtifactRole> configuredRoles = remoteOutputArtifactRoles(context.safeParameters());
        Set<FileParseArtifactRole> roles = configuredRoles.isEmpty()
                ? context.outputArtifactRoles()
                : configuredRoles;
        List<FileParseStageOutputArtifactPolicy> policies = FileParseStageOutputArtifactPolicy.forRoles(roles);
        if (!policies.isEmpty()) {
            return policies;
        }
        return List.of(FileParseStageOutputArtifactPolicy.forStage(context.processorContext().stageCode()));
    }

    private static Set<FileParseArtifactRole> remoteOutputArtifactRoles(Map<String, Object> safeParameters) {
        Object declared = safeParameters.get("remoteOutputArtifactRoles");
        if (declared == null) {
            return Set.of();
        }
        if (!(declared instanceof Iterable<?> iterable)) {
            throw new IllegalArgumentException("remoteOutputArtifactRoles must be a collection");
        }
        java.util.LinkedHashSet<FileParseArtifactRole> roles = new java.util.LinkedHashSet<>();
        for (Object value : iterable) {
            roles.add(FileParseArtifactRole.valueOf(requiredText(value, "remoteOutputArtifactRoles")));
        }
        return Set.copyOf(roles);
    }

    private PreparedOutputUpload createOutputUpload(
            ManagedFunctionStageExecutionContext context,
            FileParseStageOutputArtifactPolicy policy,
            int slot,
            String slotCode
    ) {
        InternalFileUploadResult upload = internalArtifacts.createUpload(new CreateInternalFileUploadCommand(
                context.processorContext().tenantId(),
                context.processorContext().sourceAppId(),
                new ExpectedFileBinding(
                        FILE_PARSE_REQUEST,
                        context.processorContext().requestId().toString(),
                        policy.artifactRole()
                ),
                policy.maximumBytes(),
                UPLOAD_TTL,
                uploadIdempotencyKey(context, policy.artifactRole(), slotCode),
                "async-job:" + context.jobId() + ":attempt:" + context.jobAttempt()
        ));
        return new PreparedOutputUpload(upload, policy.artifactRole(), policy.allowedContentTypes(), policy.required(), slotCode);
    }

    private FileParseOutputUpload outputUpload(Long tenantId, Long sourceAppId, PreparedOutputUpload preparedUpload, String executionReference) {
        InternalFileUploadResult upload = preparedUpload.upload();
        List<String> allowedContentTypes = preparedUpload.allowedContentTypes().stream().sorted().toList();
        InternalFileUploadUrl uploadUrl = internalArtifacts.issueUploadUrl(
                new IssueInternalFileUploadUrlCommand(
                        tenantId,
                        sourceAppId,
                        upload.fileCode(),
                        allowedContentTypes.getFirst(),
                        UPLOAD_URL_TTL, null, executionReference
                )
        );
        return new FileParseOutputUpload(
                upload.fileCode(),
                preparedUpload.artifactRole(),
                uploadUrl.uploadUrl(),
                uploadUrl.uploadMethod(),
                uploadUrl.headers(),
                allowedContentTypes,
                upload.maximumBytes(),
                preparedUpload.required(),
                preparedUpload.slotCode(),
                uploadUrl.expiresAt()
        );
    }

    private FileParseProcessorResult toProcessorResult(
            ManagedFunctionStageExecutionContext context,
            List<PreparedOutputUpload> uploads,
            ManagedFunctionInvokeResult result
    ) {
        if (result.executionStatus() == ExecutionStatus.FAILED) {
            return failedResult(result.error(), result.runtimeRequestId());
        }
        if (result.executionStatus() == ExecutionStatus.ACCEPTED) {
            return failedResult(new ManagedFunctionInvokeResult.ManagedFunctionError(
                    "UNEXPECTED_ACCEPTED",
                    "SYNC invocation must not return ACCEPTED",
                    false
            ), result.runtimeRequestId());
        }
        StageCompletion completion = codec.decodeCompletion(result.output());
        requireCompletionMatches(context, completion);
        if (completion.status() == FileParseStageOutcome.FAILED) {
            FileParseSafeError safeError = FileParseRemoteStageErrorSanitizer.completionFailure(
                    completion.safeError()
            );
            return new FileParseProcessorResult(
                    FileParseStageOutcome.FAILED,
                    safeFailurePayload(safeError, result.runtimeRequestId()),
                    List.of()
            );
        }
        if (completion.status() == FileParseStageOutcome.WAITING_CONFIRMATION) {
            throw new IllegalStateException("sync managed-function waiting confirmation is not supported");
        }
        Map<String, Object> preparedOutputRefs = safeUploadRefs(uploads);
        FileParseStageCompletionArtifacts.requirePreparedOutputUploadsMatch(
                preparedOutputRefs,
                completion.completedArtifacts(),
                completion.status() == FileParseStageOutcome.SUCCEEDED
        );
        if (!completion.completedArtifacts().isEmpty()) {
            String recalculatedDigest = FileParseStageCompletionArtifacts.aggregateOutputDigest(
                    completion.completedArtifacts()
            );
            if (!recalculatedDigest.equals(completion.outputDigest())) {
                throw new IllegalStateException("file parse stage output digest does not match completed artifacts");
            }
        }
        Map<String, Object> safePayload = new LinkedHashMap<>(completion.safePayload());
        safePayload.remove("stageOutputArtifacts");
        if (!completion.completedArtifacts().isEmpty()) {
            var finalized = artifactFinalizer.finalizeArtifacts(context.processorContext().tenantId(), context.processorContext().sourceAppId(), completion.completedArtifacts(), "async-job:" + context.jobId() + ":attempt:" + context.jobAttempt());
            safePayload.put("stageOutputArtifacts",
                    io.saasforge.fileparsing.application.pipeline.FileParseStageOutputService.finalizedArtifactRefs(finalized));
        }
        if (result.runtimeRequestId() != null && !result.runtimeRequestId().isBlank()) {
            safePayload.put("managedFunctionRuntimeRequestId", result.runtimeRequestId());
        }
        safePayload.put("remoteArtifactCount", completion.completedArtifacts().size());
        rejectAsyncWritebackMaterial(safePayload, "safePayload");
        return new FileParseProcessorResult(completion.status(), Map.copyOf(safePayload), List.of());
    }

    private static FileParseProcessorResult failedResult(
            ManagedFunctionInvokeResult.ManagedFunctionError error,
            String runtimeRequestId
    ) {
        FileParseSafeError safeError = error == null
                ? FileParseRemoteStageErrorSanitizer.invocationFailure(null, false)
                : FileParseRemoteStageErrorSanitizer.invocationFailure(error.code(), error.retryable());
        return new FileParseProcessorResult(
                FileParseStageOutcome.FAILED,
                safeFailurePayload(safeError, runtimeRequestId),
                List.of()
        );
    }

    private static Map<String, Object> safeFailurePayload(FileParseSafeError safeError, String runtimeRequestId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("errorCode", safeError.code());
        payload.put("errorMessage", safeError.message());
        payload.put("retryable", safeError.retryable());
        if (runtimeRequestId != null && !runtimeRequestId.isBlank()) {
            payload.put("managedFunctionRuntimeRequestId", runtimeRequestId);
        }
        return Map.copyOf(payload);
    }

    private static void requireCompletionMatches(
            ManagedFunctionStageExecutionContext context,
            StageCompletion completion
    ) {
        if (!invocationCode(context).equals(completion.invocationCode())
                || !context.processorContext().requestId().equals(completion.requestId())
                || context.processorContext().stageCode() != completion.stageCode()
                || context.stageAttempt() != completion.stageAttempt()) {
            throw new IllegalStateException("file parse sync completion does not match invocation");
        }
    }

    private static Map<String, Object> safeUploadRef(PreparedOutputUpload preparedUpload) {
        InternalFileUploadResult upload = preparedUpload.upload();
        Map<String, Object> values = new LinkedHashMap<>();

        values.put("fileCode", upload.fileCode());
        values.put("artifactRole", preparedUpload.artifactRole());
        values.put("allowedContentTypes", preparedUpload.allowedContentTypes().stream().sorted().toList());
        values.put("maximumBytes", upload.maximumBytes());
        values.put("required", preparedUpload.required());
        values.put("slotCode", preparedUpload.slotCode());
        values.put("expiresAt", upload.expiresAt().toString());
        return Map.copyOf(values);
    }

    private static Map<String, Object> safeUploadRefs(List<PreparedOutputUpload> uploads) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (PreparedOutputUpload upload : uploads) {
            values.put(upload.upload().fileCode(), safeUploadRef(upload));
        }
        return Map.copyOf(values);
    }

    private static String functionCode(ManagedFunctionStageExecutionContext context) {
        String expected = switch (context.processorContext().stageCode()) {
            case PREPROCESS -> FileParseFunctionDefinitionProvider.DOCUMENT_PREPROCESS_FUNCTION_CODE;
            case EXTRACT -> FileParseFunctionDefinitionProvider.DOCUMENT_EXTRACT_FUNCTION_CODE;
            default -> throw new IllegalStateException("stage does not support managed-function sync: "
                    + context.processorContext().stageCode());
        };
        Object configured = context.safeParameters().get("functionCode");
        if (configured == null || configured.toString().isBlank()) {
            return expected;
        }
        if (!expected.equals(configured.toString())) {
            throw new IllegalStateException("managed-function functionCode does not match stage");
        }
        return expected;
    }

    private static Map<String, Object> safeParametersWithoutInvocationMode(Map<String, Object> safeParameters) {
        Map<String, Object> values = new LinkedHashMap<>(safeParameters);
        values.remove("invocationMode");
        return Map.copyOf(values);
    }

    private static long timeoutSeconds(Map<String, Object> safeParameters) {
        return cappedLong(safeParameters, "timeoutSeconds", DEFAULT_TIMEOUT_SECONDS);
    }

    private static FileParseResourceProfile resourceProfile(
            Map<String, Object> safeParameters,
            long timeoutSeconds
    ) {
        return new FileParseResourceProfile(
                cappedInt(safeParameters, "maximumPages", DEFAULT_MAXIMUM_PAGES),
                cappedInt(safeParameters, "maximumArtifacts", DEFAULT_MAXIMUM_ARTIFACTS),
                cappedLong(safeParameters, "maximumBytes", DEFAULT_MAXIMUM_BYTES),
                timeoutSeconds
        );
    }

    private static int cappedInt(Map<String, Object> safeParameters, String key, int fallback) {
        Object value = safeParameters.get(key);
        if (value == null || value.toString().isBlank()) {
            return fallback;
        }
        return (int) Math.min(fallback, Math.max(1L, longValue(value, key)));
    }

    private static long cappedLong(Map<String, Object> safeParameters, String key, long fallback) {
        Object value = safeParameters.get(key);
        if (value == null || value.toString().isBlank()) {
            return fallback;
        }
        return Math.min(fallback, Math.max(1L, longValue(value, key)));
    }

    private static long longValue(Object value, String fieldName) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Long.parseLong(text);
        }
        throw new IllegalArgumentException("file parse safe parameter " + fieldName + " must be a number");
    }

    private static String invocationCode(ManagedFunctionStageExecutionContext context) {
        return "fp-sync-"
                + context.jobId()
                + "-"
                + lowerStage(context.processorContext().stageCode())
                + "-"
                + context.stageAttempt();
    }

    private static String uploadIdempotencyKey(
            ManagedFunctionStageExecutionContext context,
            String artifactRole,
            String slotCode
    ) {
        return "file-parse-stage-upload:"
                + context.processorContext().tenantId()
                + ":"
                + context.processorContext().sourceAppId()
                + ":"
                + context.processorContext().requestId()
                + ":"
                + lowerStage(context.processorContext().stageCode())
                + ":"
                + context.stageAttempt()
                + ":"
                + artifactRole.toLowerCase(Locale.ROOT).replace('_', '-')
                + ":"
                + slotCode;
    }

    private record PreparedOutputUpload(
            InternalFileUploadResult upload,
            String artifactRole,
            Set<String> allowedContentTypes,
            boolean required,
            String slotCode
    ) {
    }

    private static Map<String, Object> objectMap(Object value, String fieldName) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(fieldName + " must be an object");
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key) || key.isBlank()) {
                throw new IllegalArgumentException(fieldName + " contains invalid key");
            }
            copy.put(key, entry.getValue());
        }
        return Map.copyOf(copy);
    }

    private static Object firstPresent(Map<String, Object> payload, String first, String second) {
        Object value = payload.get(first);
        return value == null ? payload.get(second) : value;
    }

    private static long requiredLong(Object value, String fieldName) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Long.parseLong(text);
        }
        throw new IllegalArgumentException("file parse safe input " + fieldName + " must be a Long");
    }

    private static String requiredText(Object value, String fieldName) {
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException("file parse safe input " + fieldName + " must not be blank");
        }
        return value.toString();
    }

    private static String requiredText(Map<String, Object> payload, String fieldName) {
        return requiredText(payload.get(fieldName), fieldName);
    }

    private static void rejectAsyncWritebackMaterial(Object value, String path) {
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                String normalized = key.replace("-", "").replace("_", "").toLowerCase(Locale.ROOT);
                if (normalized.contains("writeback")
                        || normalized.contains("callback")
                        || normalized.contains("token")
                        || normalized.contains("authorization")) {
                    throw new IllegalArgumentException("async writeback material is not safe in " + path + "." + key);
                }
                rejectAsyncWritebackMaterial(entry.getValue(), path + "." + key);
            }
            return;
        }
        if (value instanceof Iterable<?> iterable) {
            int index = 0;
            for (Object item : iterable) {
                rejectAsyncWritebackMaterial(item, path + "[" + index + "]");
                index++;
            }
        }
    }

    private static String lowerStage(FileParseStageCode stageCode) {
        return stageCode.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
