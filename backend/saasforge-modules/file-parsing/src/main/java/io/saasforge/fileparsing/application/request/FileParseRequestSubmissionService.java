package io.saasforge.fileparsing.application.request;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.fileparsing.application.pipeline.FileParsePipelineJobPayload;
import io.saasforge.fileparsing.application.flow.FileParseRoutingConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FormalFileParseAiSource;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItemState;
import io.saasforge.fileparsing.port.AttachFileParseInputBindingCommand;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

public class FileParseRequestSubmissionService {

    public static final String JOB_TYPE = "file-parsing.pipeline";

    private final FileParseProfileRepository profileRepository;
    private final FileParseRequestRepository requestRepository;
    private final FileParseInputItemRepository inputItemRepository;
    private final FileParseArtifactRepository artifactRepository;
    private final FileParseInputBindingPort inputBindingPort;
    private final AsyncJobService asyncJobService;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final FileParsingProperties properties;
    private Supplier<FileParseRoutingConfiguration> routing = () -> null;
    private BooleanSupplier formalAiOutput = () -> false;

    public FileParseRequestSubmissionService(
            FileParseProfileRepository profileRepository,
            FileParseRequestRepository requestRepository,
            FileParseInputItemRepository inputItemRepository,
            FileParseArtifactRepository artifactRepository,
            FileParseInputBindingPort inputBindingPort,
            AsyncJobService asyncJobService,
            Supplier<Long> idSupplier,
            Clock clock,
            FileParsingProperties properties
    ) {
        this.profileRepository = Objects.requireNonNull(profileRepository, "profileRepository must not be null");
        this.requestRepository = Objects.requireNonNull(requestRepository, "requestRepository must not be null");
        this.inputItemRepository = Objects.requireNonNull(inputItemRepository, "inputItemRepository must not be null");
        this.artifactRepository = Objects.requireNonNull(artifactRepository, "artifactRepository must not be null");
        this.inputBindingPort = Objects.requireNonNull(inputBindingPort, "inputBindingPort must not be null");
        this.asyncJobService = Objects.requireNonNull(asyncJobService, "asyncJobService must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    public FileParseRequestSubmissionService withFormalAiOutput(BooleanSupplier configured) {
        formalAiOutput = Objects.requireNonNull(configured);
        return this;
    }

    public FileParseRequestSubmissionService withBusinessRouting(Supplier<FileParseRoutingConfiguration> configured) {
        routing = Objects.requireNonNull(configured);
        return this;
    }

    @Transactional
    public SubmitFileParseRequestResult submit(SubmitFileParseRequestCommand command) {
        SubmitFileParseRequestCommand requiredCommand = Objects.requireNonNull(
                command,
                "command must not be null"
        );
        return requestRepository.findSnapshotByIdempotencyKey(
                        requiredCommand.tenantId(),
                        requiredCommand.sourceAppId(),
                        requiredCommand.profileCode(),
                        requiredCommand.idempotencyKey()
                )
                .map(existing -> toExistingResult(requireMatchingExistingSnapshot(
                        existing,
                        requiredCommand,
                        loadProfileVersion(requiredCommand)
                )))
                .orElseGet(() -> submitNew(requiredCommand));
    }

    private SubmitFileParseRequestResult submitNew(SubmitFileParseRequestCommand command) {
        FileParseProfileVersion version = loadProfileVersion(command);
        requirePublished(version);
        Long requestId = requireGeneratedId(idSupplier.get(), "requestId");
        Instant createdAt = clock.instant();
        List<FileParseInputItem> inputItems = newInputItems(command, requestId, createdAt);
        List<FileParseArtifact> inputArtifacts = newInputArtifacts(command, requestId, inputItems, createdAt);
        Map<String, Object> payload = new LinkedHashMap<>(pipelinePayload(command, version, requestId));
        var routingConfiguration = routing.get();
        if (routingConfiguration != null) {
            routingConfiguration.pinForSubmission(version, command.tenantId())
                    .ifPresent(binding -> payload.put(FileParseRoutingConfiguration.JOB_PAYLOAD_KEY, binding));
        }
        payload.putAll(io.saasforge.fileparsing.application.scheduling.FileParseWorkload.metadata(inputItems, properties.getLightMaximumInputBytes()));
        payload.put(io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance.PAYLOAD_KEY,
                io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance.VERSION);
        if (formalAiOutput.getAsBoolean()) {
            payload.put(FormalFileParseAiSource.JOB_PAYLOAD_KEY, FormalFileParseAiSource.VERSION);
        }
        AsyncJob job = asyncJobService.submit(new SubmitAsyncJobCommand(
                command.tenantId(),
                command.sourceAppId(),
                JOB_TYPE,
                command.bizType(),
                command.bizId(),
                payload,
                properties.getStageMaxAttempts(),
                asyncJobIdempotencyKey(command),
                properties.getRequestTriggerMode(),
                command.priority(),
                properties.getRequestTimeout()
        ), new AsyncJobRequester(command.requestedByType(), command.requestedById()));
        FileParseRequestSnapshot request = new FileParseRequestSnapshot(
                requestId,
                command.tenantId(),
                command.sourceAppId(),
                requireStoredId(version.profileId(), "profileId"),
                requireStoredId(version.profileVersionId(), "profileVersionId"),
                version.profileCode(),
                version.businessHandlerCode(),
                command.inputFileCode(),
                command.inputDigest(),
                command.bizType(),
                command.bizId(),
                job.jobId(),
                command.idempotencyKey(),
                command.submissionMode(),
                null,
                inputItems.size(),
                inputArtifacts.size(),
                0,
                0,
                0,
                0,
                FileParseRequestStatus.CREATED,
                command.requestedByType().name(),
                command.requestedById(),
                createdAt,
                null,
                null,
                null,
                0L
        );
        requestRepository.save(request);
        inputItems.forEach(inputItemRepository::save);
        inputArtifacts.forEach(artifactRepository::save);
        command.inputItems().stream()
                .filter(input -> input.sourceBinding() != null)
                .forEach(input -> inputBindingPort.attachProcessingInput(new AttachFileParseInputBindingCommand(
                        command.tenantId(),
                        command.sourceAppId(),
                        request.requestId(),
                        input.fileCode(),
                        input.sourceBinding()
                )));
        return new SubmitFileParseRequestResult(
                request.requestId(),
                request.asyncJobId(),
                request.profileVersionId(),
                request.status(),
                false
        );
    }

    private FileParseRequestSnapshot requireMatchingExistingSnapshot(
            FileParseRequestSnapshot existing,
            SubmitFileParseRequestCommand command,
            FileParseProfileVersion requestedVersion
    ) {
        if (!Objects.equals(existing.profileVersionId(), requireStoredId(
                requestedVersion.profileVersionId(),
                "profileVersionId"
        ))) {
            throw new IllegalStateException("idempotent file parse request profileVersionId mismatch");
        }
        if (!Objects.equals(existing.profileId(), requireStoredId(requestedVersion.profileId(), "profileId"))) {
            throw new IllegalStateException("idempotent file parse request profileId mismatch");
        }
        if (existing.submissionMode() != command.submissionMode()) {
            throw new IllegalStateException("idempotent file parse request submissionMode mismatch");
        }
        if (!Objects.equals(existing.inputFileCode(), command.inputFileCode())) {
            throw new IllegalStateException("idempotent file parse request inputFileCode mismatch");
        }
        if (!Objects.equals(existing.inputDigest(), command.inputDigest())) {
            throw new IllegalStateException("idempotent file parse request inputDigest mismatch");
        }
        if (!Objects.equals(existing.bizType(), command.bizType())) {
            throw new IllegalStateException("idempotent file parse request bizType mismatch");
        }
        if (!Objects.equals(existing.bizId(), command.bizId())) {
            throw new IllegalStateException("idempotent file parse request bizId mismatch");
        }
        if (existing.inputItemCount() != command.inputItems().size()) {
            throw new IllegalStateException("idempotent file parse request input item count mismatch");
        }
        List<FileParseInputItem> existingItems = inputItemRepository.findByRequestId(
                command.tenantId(),
                command.sourceAppId(),
                existing.requestId()
        );
        if (existingItems.size() != command.inputItems().size()) {
            throw new IllegalStateException("idempotent file parse request persisted input item count mismatch");
        }
        for (int index = 0; index < existingItems.size(); index++) {
            requireMatchingInputFingerprint(existingItems.get(index), command.inputItems().get(index), index);
        }
        return existing;
    }

    private SubmitFileParseRequestResult toExistingResult(FileParseRequestSnapshot existing) {
        return new SubmitFileParseRequestResult(
                existing.requestId(),
                existing.asyncJobId(),
                existing.profileVersionId(),
                existing.status(),
                true
        );
    }

    private static Map<String, Object> pipelinePayload(
            SubmitFileParseRequestCommand command,
            FileParseProfileVersion version,
            Long requestId
    ) {
        Map<String, Object> payload = new LinkedHashMap<>(new FileParsePipelineJobPayload(
                requestId, version.profileCode(), requireStoredId(version.profileVersionId(), "profileVersionId"),
                version.versionNo(), version.businessHandlerCode(), command.inputFileCode(), command.inputDigest(),
                command.bizType(), command.bizId()).toMap());
        payload.put("submissionMode", command.submissionMode().name());
        payload.put("inputItemCount", command.inputItems().size());
        return Map.copyOf(payload);
    }

    private List<FileParseInputItem> newInputItems(
            SubmitFileParseRequestCommand command,
            Long requestId,
            Instant createdAt
    ) {
        List<FileParseInputItem> items = new ArrayList<>();
        for (SubmitFileParseInputItemCommand input : command.inputItems()) {
            items.add(new FileParseInputItem(
                    requireGeneratedId(idSupplier.get(), "inputItemId"),
                    command.tenantId(),
                    command.sourceAppId(),
                    requestId,
                    null,
                    input.sourceKind(),
                    input.fileCode(),
                    input.clientFileId(),
                    input.safeFilename(),
                    input.contentType(),
                    input.sizeBytes(),
                    input.checksumSha256(),
                    null,
                    input.itemOrder(),
                    FileParseInputItemState.PENDING,
                    Map.of(),
                    command.requestedByType().name(),
                    command.requestedById(),
                    createdAt
            ));
        }
        return List.copyOf(items);
    }

    private List<FileParseArtifact> newInputArtifacts(
            SubmitFileParseRequestCommand command,
            Long requestId,
            List<FileParseInputItem> inputItems,
            Instant createdAt
    ) {
        List<FileParseArtifact> artifacts = new ArrayList<>();
        for (FileParseInputItem input : inputItems) {
            artifacts.add(new FileParseArtifact(
                    requireGeneratedId(idSupplier.get(), "artifactId"),
                    command.tenantId(),
                    command.sourceAppId(),
                    requestId,
                    input.inputItemId(),
                    null,
                    FileParseArtifactRole.INPUT,
                    input.fileCode(),
                    input.contentType(),
                    input.sizeBytes(),
                    input.checksumSha256(),
                    null,
                    null,
                    null,
                    null,
                    true,
                    false,
                    Map.of(),
                    command.requestedByType().name(),
                    command.requestedById(),
                    null,
                    createdAt
            ));
        }
        return List.copyOf(artifacts);
    }

    private static String asyncJobIdempotencyKey(SubmitFileParseRequestCommand command) {
        String rawKey = command.tenantId() + "/"
                + command.sourceAppId() + "/"
                + command.profileCode() + "/"
                + command.idempotencyKey();
        return "file-parse:" + sha256Hex(rawKey);
    }

    private FileParseProfileVersion loadProfileVersion(SubmitFileParseRequestCommand command) {
        return profileRepository.findVersion(
                        command.sourceAppId(),
                        command.profileCode(),
                        command.profileVersionNo()
                )
                .orElseThrow(() -> new IllegalArgumentException(
                        "file parse profile version not found: appId=" + command.sourceAppId()
                                + " profileCode=" + command.profileCode()
                                + " versionNo=" + command.profileVersionNo()
                ));
    }

    private static void requireMatchingInputFingerprint(
            FileParseInputItem existing,
            SubmitFileParseInputItemCommand submitted,
            int index
    ) {
        requireSameFingerprintValue(index, "sourceKind", existing.sourceKind(), submitted.sourceKind());
        requireSameFingerprintValue(index, "fileCode", existing.fileCode(), submitted.fileCode());
        requireSameFingerprintValue(index, "clientFileId", existing.clientFileId(), submitted.clientFileId());
        requireSameFingerprintValue(index, "safeFilename", existing.originalFilenameSafe(), submitted.safeFilename());
        requireSameFingerprintValue(index, "contentType", existing.contentType(), submitted.contentType());
        requireSameFingerprintValue(index, "sizeBytes", existing.sizeBytes(), submitted.sizeBytes());
        requireSameFingerprintValue(index, "checksumSha256", existing.checksumSha256(), submitted.checksumSha256());
        requireSameFingerprintValue(index, "itemOrder", existing.itemOrder(), submitted.itemOrder());
    }

    private static void requireSameFingerprintValue(int index, String fieldName, Object existing, Object submitted) {
        if (!Objects.equals(existing, submitted)) {
            throw new IllegalStateException("idempotent file parse request input item fingerprint mismatch: item["
                    + index + "]." + fieldName);
        }
    }

    private static void requirePublished(FileParseProfileVersion version) {
        if (version.status() != FileParseProfileVersion.Status.PUBLISHED) {
            throw new IllegalStateException(
                    "file parse profile version must be published: appId=" + version.appId()
                            + " profileCode=" + version.profileCode()
                            + " versionNo=" + version.versionNo()
            );
        }
    }

    private static Long requireGeneratedId(Long value, String fieldName) {
        if (value == null) {
            throw new IllegalStateException(fieldName + " supplier returned null");
        }
        return value;
    }

    private static Long requireStoredId(Long value, String fieldName) {
        if (value == null) {
            throw new IllegalStateException("published profile version is missing " + fieldName);
        }
        return value;
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }
}
