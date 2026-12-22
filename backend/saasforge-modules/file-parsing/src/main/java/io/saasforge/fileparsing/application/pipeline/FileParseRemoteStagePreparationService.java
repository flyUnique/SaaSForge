package io.saasforge.fileparsing.application.pipeline;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparation;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPrepared;
import io.saasforge.file.application.CreateInternalFileUploadCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileUploadResult;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.adapter.managedfunction.FileParseFunctionDefinitionProvider;
import io.saasforge.fileparsing.adapter.managedfunction.FileParseStageEnvelopeCodec;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseResourceProfile;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutputArtifactPolicy;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

public class FileParseRemoteStagePreparationService {

    private static final String FILE_PARSE_REQUEST = "FILE_PARSE_REQUEST";
    private static final String INPUT_ARTIFACT_ROLE = "INPUT";
    private static final Duration UPLOAD_TTL = Duration.ofMinutes(10);

    private final FileParseStageReceiptRepository receiptRepository;
    private final InternalArtifactApplicationService internalArtifacts;
    private final Supplier<Long> idSupplier;
    private final Supplier<FileParseRemoteStageDispatchSubmitter> dispatchSubmitterSupplier;
    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private FileParseRequestRepository requestRepository;
    private FileParseProfileRepository profileRepository;

    public FileParseRemoteStagePreparationService withProfiles(FileParseProfileRepository profileRepository) {
        this.profileRepository = Objects.requireNonNull(profileRepository);
        return this;
    }

    public FileParseRemoteStagePreparationService withRequests(
            FileParseRequestRepository requestRepository) {
        this.requestRepository = Objects.requireNonNull(requestRepository);
        return this;
    }

    public FileParseRemoteStagePreparationService(
            FileParseStageReceiptRepository receiptRepository,
            InternalArtifactApplicationService internalArtifacts,
            Supplier<Long> idSupplier,
            Supplier<FileParseRemoteStageDispatchSubmitter> dispatchSubmitterSupplier
    ) {
        this.receiptRepository = Objects.requireNonNull(receiptRepository, "receiptRepository must not be null");
        this.internalArtifacts = Objects.requireNonNull(internalArtifacts, "internalArtifacts must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.dispatchSubmitterSupplier = Objects.requireNonNull(
                dispatchSubmitterSupplier,
                "dispatchSubmitterSupplier must not be null"
        );
    }

    /** Check FileParse-only metadata before projecting the common preparation fields. */
    public Map<String, Object> validatePreparation(AsyncJobWaitingCallbackPreparation preparation) {
        if (!"file_parse_stage".equals(preparation.preparationCode())) throw unsafePreparation();
        var payload = new LinkedHashMap<>(preparation.safePayload());
        var parsed = StagePreparationPayload.from(payload);
        if (parsed.stageCode() != FileParseStageCode.PREPROCESS && parsed.stageCode() != FileParseStageCode.EXTRACT)
            throw unsafePreparation();
        requireDigest(parsed.inputDigest());
        if (parsed.upstreamInputDigest() != null) requireDigest(parsed.upstreamInputDigest());
        validateSafePlan(parsed.stageCode(), parsed.safeParameters());
        var primary = StagePreparationPayload.safeInputArtifact(requiredObject(payload, "file"));
        if (!parsed.inputArtifacts().getFirst().equals(primary)) throw unsafePreparation();
        payload.remove("files");
        payload.remove("upstreamInputDigest");
        payload.remove("outputArtifactRoles");
        payload.remove("safeParameters");
        return Map.copyOf(payload);
    }

    private static void requireDigest(String value) {
        if (!value.matches("(?:sha256:)?[0-9a-f]{64}")) throw unsafePreparation();
    }

    private static IllegalArgumentException unsafePreparation() {
        return new IllegalArgumentException("unsafe file parse remote preparation payload");
    }

    private static void validateSafePlan(FileParseStageCode stage, Map<String, Object> parameters) {
        rejectAuthorizationMaterial(parameters, "safeParameters");
        for (var field : parameters.entrySet()) {
            String key = field.getKey();
            Object value = field.getValue();
            switch (key) {
                case "contractVersion" -> {
                    if (!FileParseStageEnvelopeCodec.CONTRACT_VERSION.equals(value)) throw unsafePreparation();
                }
                case "functionCode" -> {
                    String expected = stage == FileParseStageCode.PREPROCESS
                            ? FileParseFunctionDefinitionProvider.DOCUMENT_PREPROCESS_FUNCTION_CODE
                            : FileParseFunctionDefinitionProvider.DOCUMENT_EXTRACT_FUNCTION_CODE;
                    if (!expected.equals(value)) throw unsafePreparation();
                }
                case "invocationMode" -> {
                    if (!"ASYNC".equals(value)) throw unsafePreparation();
                }
                case "remoteOutputArtifactRoles" -> StagePreparationPayload.outputArtifactRoles(Map.of(), parameters);
                default -> validatePlanValue(key, value, 0);
            }
        }
    }

    private static void validatePlanValue(String key, Object value, int depth) {
        if (depth > 6 || !key.matches("[A-Za-z][A-Za-z0-9_.-]{0,127}")) throw unsafePreparation();
        if (value instanceof Map<?, ?> object) {
            object.forEach((name, item) -> {
                if (!(name instanceof String field)) throw unsafePreparation();
                validatePlanValue(field, item, depth + 1);
            });
        } else if (value instanceof List<?> items) {
            if (items.size() > 64) throw unsafePreparation();
            items.forEach(item -> validatePlanValue(key, item, depth + 1));
        } else if (value instanceof String text) {
            if (!text.matches("[A-Za-z0-9][A-Za-z0-9_.+/-]{0,127}") || text.contains("//")
                    || text.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]{16,}")) throw unsafePreparation();
        } else if (!(value instanceof Number) && !(value instanceof Boolean)) {
            throw unsafePreparation();
        }
    }

    public AsyncJobWaitingCallbackPrepared prepare(
            AsyncJob job,
            AsyncJobWaitingCallbackPreparation preparation,
            Instant now
    ) {
        Objects.requireNonNull(job, "job must not be null");
        Objects.requireNonNull(preparation, "preparation must not be null");
        Objects.requireNonNull(now, "now must not be null");
        StagePreparationPayload payload = StagePreparationPayload.from(preparation.safePayload());
        requireJobMatchesPreparation(job, payload);
        requirePublishedPlan(job, payload);
        if (requestRepository != null) {
            var request = requestRepository.findByIdForUpdate(job.tenantId(), job.sourceAppId(), payload.requestId())
                    .orElseThrow(() -> new IllegalStateException("file parse request is unavailable"));
            Object expected = preparation.safePayload().get("requestVersion");
            if (expected == null || request.versionNo() != Long.parseLong(expected.toString())
                    || (request.status() != FileParseRequestStatus.PROCESSING
                    && request.status() != FileParseRequestStatus.CREATED)) {
                throw new IllegalStateException("file parse callback preparation generation is stale");
            }
            if (!requestRepository.compareAndSetState(job.tenantId(), job.sourceAppId(), payload.requestId(),
                    request.versionNo(), FileParseRequestStatus.WAITING_CALLBACK,
                    payload.stageCode(), null, now)) {
                throw new IllegalStateException("file parse request changed during callback preparation");
            }
        }
        return receiptRepository.findByStageAttempt(
                        job.tenantId(),
                        job.sourceAppId(),
                        payload.requestId(),
                        payload.stageCode(),
                        payload.stageAttempt()
                )
                .map(existing -> reuseExisting(job, existing, payload))
                .orElseGet(() -> createPreparedReceipt(job, payload, now));
    }

    public void cancel(AsyncJob job, Instant now) {
        Objects.requireNonNull(job, "job must not be null");
        receiptRepository.cancelDispatchPendingByJob(
                job.tenantId(),
                job.sourceAppId(),
                job.jobId(),
                Math.max(1, job.attempts()),
                Objects.requireNonNull(now, "now must not be null")
        );
    }

    private AsyncJobWaitingCallbackPrepared createPreparedReceipt(
            AsyncJob job,
            StagePreparationPayload payload,
            Instant now
    ) {
        List<PreparedOutputUpload> uploads = createOutputUploads(job, payload);
        Long receiptId = requireGeneratedId();
        String invocationCode = "fp-" + receiptId;
        FileParseStageReceiptSnapshot receipt = new FileParseStageReceiptSnapshot(
                receiptId,
                job.tenantId(),
                job.sourceAppId(),
                payload.requestId(),
                job.jobId(),
                payload.stageCode(),
                payload.stageOrder(),
                payload.processorCode(),
                payload.processorVersion(),
                payload.stageAttempt(),
                Math.max(1, job.attempts()),
                stageIdempotencyKey(job, payload),
                FileParseExecutionTarget.MANAGED_FUNCTION,
                invocationCode,
                FileParseStageReceiptStatus.DISPATCH_PENDING,
                payload.inputDigest(),
                null,
                inputArtifactRefs(payload.inputArtifacts()),
                outputArtifactRefs(uploads),
                safePreparationMetrics(payload),
                null,
                false,
                payload.deadlineAt(),
                now,
                null,
                null,
                0,
                payload.requestVersion() + 1,
                null,
                null,
                null,
                Map.of("profileVersionId", payload.profileVersionId().toString()),
                null
        );
        rejectAuthorizationMaterial(receipt.inputArtifactRefs(), "inputArtifactRefs");
        rejectAuthorizationMaterial(receipt.outputArtifactRefs(), "outputArtifactRefs");
        rejectAuthorizationMaterial(receipt.safeMetrics(), "safeMetrics");
        receiptRepository.save(receipt);
        submitDispatchJob(job, receipt);
        return preparedEvidence(receipt);
    }

    private AsyncJobWaitingCallbackPrepared reuseExisting(
            AsyncJob job,
            FileParseStageReceiptSnapshot existing,
            StagePreparationPayload payload
    ) {
        if (existing.stageCode() != payload.stageCode()
                || !existing.asyncJobId().equals(job.jobId())
                || existing.jobAttempt() != Math.max(1, job.attempts())
                || existing.stageAttempt() != payload.stageAttempt()
                || !existing.inputDigest().equals(payload.inputDigest())) {
            throw new IllegalStateException("file parse stage receipt conflicts with preparation payload");
        }
        submitDispatchJob(job, existing);
        return preparedEvidence(existing);
    }

    private void submitDispatchJob(AsyncJob job, FileParseStageReceiptSnapshot receipt) {
        FileParseRemoteStageDispatchSubmitter submitter = dispatchSubmitterSupplier.get();
        if (submitter == null) {
            throw new IllegalStateException("file parse remote dispatch submitter is required");
        }
        submitter.submit(job, receipt);
    }

    private static List<FileParseStageOutputArtifactPolicy> outputPolicies(StagePreparationPayload payload) {
        List<FileParseStageOutputArtifactPolicy> policies =
                FileParseStageOutputArtifactPolicy.forRoles(payload.outputArtifactRoles());
        if (!policies.isEmpty()) {
            return policies;
        }
        return List.of(FileParseStageOutputArtifactPolicy.forStage(payload.stageCode()));
    }

    private List<PreparedOutputUpload> createOutputUploads(AsyncJob job, StagePreparationPayload payload) {
        FileParseResourceProfile resourceProfile = resourceProfile(payload);
        return FileParseStageOutputArtifactPolicy.expandWithinResourceProfile(outputPolicies(payload), resourceProfile)
                .stream()
                .map(slot -> createOutputUpload(
                        job,
                        payload,
                        slot.policy(),
                        slot.slotCode()
                ))
                .toList();
    }

    private PreparedOutputUpload createOutputUpload(
            AsyncJob job,
            StagePreparationPayload payload,
            FileParseStageOutputArtifactPolicy policy,
            String slotCode
    ) {
        InternalFileUploadResult upload = internalArtifacts.createUpload(new CreateInternalFileUploadCommand(
                job.tenantId(),
                job.sourceAppId(),
                new ExpectedFileBinding(
                        FILE_PARSE_REQUEST,
                        payload.requestId().toString(),
                        policy.artifactRole()
                ),
                policy.maximumBytes(),
                UPLOAD_TTL,
                uploadIdempotencyKey(job, payload, policy.artifactRole(), slotCode),
                executionRef(job.jobId(), Math.max(1, job.attempts()))
        ));
        return new PreparedOutputUpload(upload, policy.artifactRole(), policy.allowedContentTypes(), policy.required(), slotCode);
    }

    private AsyncJobWaitingCallbackPrepared preparedEvidence(FileParseStageReceiptSnapshot receipt) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("receiptId", receipt.receiptId().toString());
        evidence.put("invocationCode", receipt.invocationCode());
        evidence.put("stageCode", receipt.stageCode().name());
        evidence.put("stageAttempt", receipt.stageAttempt());
        evidence.put("inputDigest", receipt.inputDigest());
        evidence.put("deadlineAt", receipt.callbackDeadline().toString());
        rejectAuthorizationMaterial(evidence, "prepareEvidence");
        return new AsyncJobWaitingCallbackPrepared(
                "prepare-cloud-function-" + receipt.jobAttempt() + "-" + lowerStage(receipt.stageCode()),
                Map.copyOf(evidence)
        );
    }

    private void requirePublishedPlan(AsyncJob job, StagePreparationPayload payload) {
        if (profileRepository == null) return;
        var selection = FileParsePipelineJobPayload.from(job);
        var published = profileRepository.findVersion(job.sourceAppId(), selection.profileCode(), selection.profileVersionNo())
                .filter(profile -> profile.profileVersionId().equals(payload.profileVersionId())
                        && selection.profileVersionId().equals(profile.profileVersionId()))
                .orElseThrow(FileParseRemoteStagePreparationService::unsafePreparation);
        var stage = published.stageConfig().stream().filter(value -> value.stageCode() == payload.stageCode()
                        && value.processorCode().equals(payload.processorCode()) && value.processorVersion().equals(payload.processorVersion()))
                .findFirst().orElseThrow(FileParseRemoteStagePreparationService::unsafePreparation);
        for (var field : payload.safeParameters().entrySet()) {
            switch (field.getKey()) {
                case "functionCode", "contractVersion", "invocationMode" -> { }
                case "maximumPages", "maximumArtifacts", "maximumBytes", "timeoutSeconds" -> {
                    if (io.saasforge.common.json.LongValueContract.nonNegativeNumber(field.getValue(), field.getKey()) < 1)
                        throw unsafePreparation();
                }
                default -> {
                    if (!objectMapper.valueToTree(field.getValue()).equals(objectMapper.valueToTree(stage.safeParameters().get(field.getKey()))))
                        throw unsafePreparation();
                }
            }
        }
    }

    private void requireJobMatchesPreparation(AsyncJob job, StagePreparationPayload payload) {
        if (!payload.requestId().equals(requiredLong(job.payload(), "requestId"))) {
            throw new IllegalStateException("file parse stage preparation request does not match async job");
        }
        if (!matchesTrustedInputDigest(job, payload)) {
            throw new IllegalStateException("file parse stage preparation input digest does not match async job");
        }
    }

    private boolean matchesTrustedInputDigest(AsyncJob job, StagePreparationPayload payload) {
        String trustedInputDigest = payload.upstreamInputDigest() == null
                ? payload.inputDigest()
                : payload.upstreamInputDigest();
        return receiptRepository.findByRequestId(job.tenantId(), job.sourceAppId(), payload.requestId()).stream()
                .filter(receipt -> receipt.status() == FileParseStageReceiptStatus.SUCCEEDED)
                .filter(receipt -> receipt.stageOrder() < payload.stageOrder())
                .max(Comparator.comparingInt(FileParseStageReceiptSnapshot::stageOrder)
                        .thenComparing(FileParseStageReceiptSnapshot::receiptId))
                .map(receipt -> trustedInputDigest.equals(receipt.outputDigest()))
                .orElseGet(() -> trustedInputDigest.equals(requiredText(job.payload(), "inputDigest")));
    }

    private Map<String, Object> safePreparationMetrics(StagePreparationPayload payload) {
        Map<String, Object> metrics = new LinkedHashMap<>();
        if (!payload.safeParameters().isEmpty()) {
            metrics.put("safeParameters", payload.safeParameters());
        }
        if (!payload.outputArtifactRoles().isEmpty()) {
            metrics.put("outputArtifactRoles", payload.outputArtifactRoles().stream().map(Enum::name).sorted().toList());
        }
        return Map.copyOf(metrics);
    }

    private static Map<String, Object> inputArtifactRefs(List<Map<String, Object>> inputArtifacts) {
        Map<String, Object> refs = new LinkedHashMap<>();
        for (Map<String, Object> artifact : inputArtifacts) {
            String role = requiredText(artifact, "artifactRole");
            String key = role;
            if (refs.containsKey(key)) {
                key = role + ":" + requiredText(artifact, "fileCode");
            }
            refs.put(key, artifact);
        }
        return Map.copyOf(refs);
    }

    private static Map<String, Object> outputArtifactRefs(List<PreparedOutputUpload> uploads) {
        Map<String, Object> refs = new LinkedHashMap<>();
        for (PreparedOutputUpload upload : uploads) {
            refs.put(upload.upload().fileCode(), safeUploadRef(upload));
        }
        return Map.copyOf(refs);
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

    private String stageIdempotencyKey(AsyncJob job, StagePreparationPayload payload) {
        return CanonicalJson.sha256Hex(objectMapper.valueToTree(Map.of(
                "tenantId", job.tenantId().toString(),
                "sourceAppId", job.sourceAppId().toString(),
                "requestId", payload.requestId().toString(),
                "stageCode", payload.stageCode().name(),
                "stageAttempt", payload.stageAttempt(),
                "inputDigest", payload.inputDigest()
        )));
    }

    private static String uploadIdempotencyKey(
            AsyncJob job,
            StagePreparationPayload payload,
            String artifactRole,
            String slotCode
    ) {
        return "file-parse-stage-upload:"
                + job.tenantId()
                + ":"
                + job.sourceAppId()
                + ":"
                + payload.requestId()
                + ":"
                + lowerStage(payload.stageCode())
                + ":"
                + payload.stageAttempt()
                + ":"
                + artifactRole.toLowerCase(Locale.ROOT).replace('_', '-')
                + ":"
                + slotCode;
    }

    public static String executionRef(Long asyncJobId, int jobAttempt) {
        return "async-job:" + asyncJobId + ":attempt:" + jobAttempt;
    }

    private static FileParseResourceProfile resourceProfile(StagePreparationPayload payload) {
        Map<String, Object> safeParameters = payload.safeParameters();
        return new FileParseResourceProfile(
                cappedInt(safeParameters, "maximumPages", 20),
                cappedInt(safeParameters, "maximumArtifacts", 64),
                cappedLong(safeParameters, "maximumBytes", 20L * 1024L * 1024L),
                cappedLong(safeParameters, "timeoutSeconds", 300L)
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

    private Long requireGeneratedId() {
        Long receiptId = idSupplier.get();
        if (receiptId == null || receiptId < 1L) {
            throw new IllegalStateException("receiptId supplier returned invalid value");
        }
        return receiptId;
    }

    private static String lowerStage(FileParseStageCode stageCode) {
        return stageCode.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static Long requiredLong(Map<String, Object> payload, String fieldName) {
        Object value = payload.get(fieldName);
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Long.parseLong(text);
        }
        throw new IllegalArgumentException(fieldName + " must be a positive integer");
    }

    private static int requiredInt(Map<String, Object> payload, String fieldName) {
        Long parsed = requiredLong(payload, fieldName);
        if (parsed > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(fieldName + " is too large");
        }
        return parsed.intValue();
    }

    private static long requiredLongValue(Map<String, Object> payload, String fieldName) {
        return requiredLong(payload, fieldName);
    }

    private static String requiredText(Map<String, Object> payload, String fieldName) {
        Object value = payload.get(fieldName);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.toString();
    }

    private static Instant requiredInstant(Map<String, Object> payload, String fieldName) {
        return Instant.parse(requiredText(payload, fieldName));
    }

    private static Map<String, Object> requiredObject(Map<String, Object> payload, String fieldName) {
        Object value = payload.get(fieldName);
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> optionalObject(Map<String, Object> payload, String fieldName) {
        Object value = payload.get(fieldName);
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(fieldName + " must be an object");
        }
        return Map.copyOf((Map<String, Object>) map);
    }

    private static void rejectAuthorizationMaterial(Object value, String path) {
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                String normalized = key.replace("-", "").replace("_", "").toLowerCase(Locale.ROOT);
                if (normalized.contains("url")
                        || normalized.contains("uri")
                        || normalized.contains("header")
                        || normalized.contains("token")
                        || normalized.contains("authorization")) {
                    throw new IllegalArgumentException("authorization material is not safe in " + path + "." + key);
                }
                rejectAuthorizationMaterial(entry.getValue(), path + "." + key);
            }
            return;
        }
        if (value instanceof Iterable<?> iterable) {
            int index = 0;
            for (Object item : iterable) {
                rejectAuthorizationMaterial(item, path + "[" + index + "]");
                index++;
            }
        }
    }

    private record StagePreparationPayload(
            Long requestId,
            Long profileVersionId,
            long requestVersion,
            FileParseStageCode stageCode,
            int stageOrder,
            int stageAttempt,
            String inputDigest,
            String upstreamInputDigest,
            Instant deadlineAt,
            String processorCode,
            String processorVersion,
            List<Map<String, Object>> inputArtifacts,
            Set<FileParseArtifactRole> outputArtifactRoles,
            Map<String, Object> safeParameters
    ) {

        private static StagePreparationPayload from(Map<String, Object> payload) {
            Objects.requireNonNull(payload, "preparation payload must not be null");
            Map<String, Object> safeParameters = optionalObject(payload, "safeParameters");
            List<Map<String, Object>> inputArtifacts = inputArtifacts(payload);
            Set<FileParseArtifactRole> outputArtifactRoles = outputArtifactRoles(payload, safeParameters);
            return new StagePreparationPayload(
                    requiredLong(payload, "requestId"),
                    requiredLong(payload, "profileVersionId"),
                    requiredLongValue(payload, "requestVersion"),
                    FileParseStageCode.valueOf(requiredText(payload, "stageCode")),
                    requiredInt(payload, "stageOrder"),
                    requiredInt(payload, "stageAttempt"),
                    requiredText(payload, "inputDigest"),
                    optionalText(payload, "upstreamInputDigest"),
                    requiredInstant(payload, "deadlineAt"),
                    requiredText(payload, "processorCode"),
                    requiredText(payload, "processorVersion"),
                    inputArtifacts,
                    outputArtifactRoles,
                    safeParameters
            );
        }

        private static List<Map<String, Object>> inputArtifacts(Map<String, Object> payload) {
            Object files = payload.get("files");
            if (files == null) return List.of(safeInputArtifact(requiredObject(payload, "file")));
            if (!(files instanceof List<?> list) || list.isEmpty() || list.size() > 64) throw unsafePreparation();
            var inputs = list.stream().map(item -> safeInputArtifact(objectMap(item, "file"))).toList();
            if (inputs.stream().map(file -> file.get("fileCode")).distinct().count() != inputs.size()) throw unsafePreparation();
            return inputs;
        }

        private static Map<String, Object> safeInputArtifact(Map<String, Object> inputArtifact) {
            if (!inputArtifact.keySet().equals(Set.of("fileCode", "artifactRole", "safeFilename", "contentType", "sizeBytes", "checksumSha256")))
                throw unsafePreparation();
            String code = exactText(inputArtifact, "fileCode");
            String role = exactText(inputArtifact, "artifactRole");
            String filename = exactText(inputArtifact, "safeFilename");
            String type = exactText(inputArtifact, "contentType");
            String checksum = exactText(inputArtifact, "checksumSha256");
            if (!code.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")
                    || !filename.matches("[\\p{L}\\p{N}._() -]{1,255}") || filename.contains("..")
                    || !type.matches("[a-z0-9][a-z0-9.+-]{0,63}/[a-z0-9][a-z0-9.+-]{0,63}")
                    || !checksum.matches("[0-9a-f]{64}")) throw unsafePreparation();
            FileParseArtifactRole.valueOf(role);
            io.saasforge.common.json.LongValueContract.nonNegativeNumber(inputArtifact.get("sizeBytes"), "sizeBytes");
            Map<String, Object> safeInputArtifact = Map.of(
                    "fileCode", requiredText(inputArtifact, "fileCode"),
                    "artifactRole", requiredText(inputArtifact, "artifactRole"),
                    "safeFilename", requiredText(inputArtifact, "safeFilename"),
                    "contentType", requiredText(inputArtifact, "contentType").toLowerCase(Locale.ROOT),
                    "sizeBytes", requiredLongValue(inputArtifact, "sizeBytes"),
                    "checksumSha256", requiredText(inputArtifact, "checksumSha256").toLowerCase(Locale.ROOT)
            );
            rejectAuthorizationMaterial(safeInputArtifact, "file");
            return safeInputArtifact;
        }

        private static String exactText(Map<String, Object> payload, String key) {
            if (!(payload.get(key) instanceof String value)) throw unsafePreparation();
            return value;
        }

        private static Set<FileParseArtifactRole> outputArtifactRoles(
                Map<String, Object> payload,
                Map<String, Object> safeParameters
        ) {
            Object declared = payload.get("outputArtifactRoles");
            if (declared == null) {
                declared = safeParameters.get("remoteOutputArtifactRoles");
            }
            if (declared == null) {
                return Set.of();
            }
            if (!(declared instanceof List<?> list) || list.isEmpty() || list.size() > FileParseArtifactRole.values().length)
                throw unsafePreparation();
            java.util.LinkedHashSet<FileParseArtifactRole> roles = new java.util.LinkedHashSet<>();
            for (Object value : list) {
                if (!(value instanceof String role) || !roles.add(FileParseArtifactRole.valueOf(role))) throw unsafePreparation();
            }
            return Set.copyOf(roles);
        }

        private static String textValue(Object value, String fieldName) {
            if (value == null || value.toString().isBlank()) {
                throw new IllegalArgumentException(fieldName + " must not be blank");
            }
            return value.toString();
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
    }

    private static String optionalText(Map<String, Object> payload, String fieldName) {
        Object value = payload.get(fieldName);
        if (value == null) {
            return null;
        }
        if (value.toString().isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank when present");
        }
        return value.toString();
    }

    private record PreparedOutputUpload(
            InternalFileUploadResult upload,
            String artifactRole,
            Set<String> allowedContentTypes,
            boolean required,
            String slotCode
    ) {
    }

}
