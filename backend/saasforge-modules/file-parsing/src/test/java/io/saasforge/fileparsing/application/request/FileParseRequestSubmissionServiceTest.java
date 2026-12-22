package io.saasforge.fileparsing.application.request;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequest;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItemState;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.AttachFileParseInputBindingCommand;
import io.saasforge.fileparsing.port.DescribeFileParseSourceInputCommand;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseInputBindingPort;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseSourceInputDescriptor;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseRequestSubmissionServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-24T00:00:00Z");
    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String SECOND_DIGEST =
            "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789";

    private final AsyncJobService asyncJobService = mock(AsyncJobService.class);
    private final InMemoryProfileRepository profileRepository = new InMemoryProfileRepository();
    private final InMemoryRequestRepository requestRepository = new InMemoryRequestRepository();
    private final InMemoryInputItemRepository inputItems = new InMemoryInputItemRepository();
    private final InMemoryArtifactRepository artifacts = new InMemoryArtifactRepository();
    private final NoopInputBindingPort inputBindingPort = new NoopInputBindingPort();
    private final Supplier<Long> ids = new SequentialIdSupplier(301L);
    private final FileParsingProperties properties = new FileParsingProperties();

    @Test
    void submitsNewRequestWithPublishedProfileAndAsyncJobPayload() {
        properties.setRequestTimeout(Duration.ofMinutes(5));
        properties.setStageMaxAttempts(2);
        FileParseProfileVersion version = profileVersion(FileParseProfileVersion.Status.PUBLISHED);
        profileRepository.add(version);
        when(asyncJobService.submit(any(SubmitAsyncJobCommand.class), any(AsyncJobRequester.class)))
                .thenReturn(asyncJob(401L));
        FileParseRequestSubmissionService service = service();

        SubmitFileParseRequestResult result = service.submit(command("idem-1"));

        assertThat(result.reusedExisting()).isFalse();
        assertThat(result.requestId()).isEqualTo(301L);
        assertThat(result.asyncJobId()).isEqualTo(401L);
        assertThat(result.profileVersionId()).isEqualTo(201L);
        assertThat(result.status()).isEqualTo(FileParseRequestStatus.CREATED);
        assertThat(requestRepository.saved()).hasSize(1);

        FileParseRequestSnapshot saved = requestRepository.saved().get(0);
        assertThat(saved.requestId()).isEqualTo(301L);
        assertThat(saved.tenantId()).isEqualTo(7L);
        assertThat(saved.sourceAppId()).isEqualTo(1L);
        assertThat(saved.profileId()).isEqualTo(101L);
        assertThat(saved.profileVersionId()).isEqualTo(201L);
        assertThat(saved.profileCode()).isEqualTo("invoice");
        assertThat(saved.businessHandlerCode()).isEqualTo("invoice-handler");
        assertThat(saved.inputFileCode()).isEqualTo("F001");
        assertThat(saved.inputDigest()).isEqualTo(DIGEST);
        assertThat(saved.bizType()).isEqualTo("ORDER");
        assertThat(saved.bizId()).isEqualTo("9001");
        assertThat(saved.asyncJobId()).isEqualTo(401L);
        assertThat(saved.idempotencyKey()).isEqualTo("idem-1");
        assertThat(saved.submissionMode()).isEqualTo(FileParseSubmissionMode.SINGLE_FILE);
        assertThat(saved.currentStageCode()).isNull();
        assertThat(saved.inputItemCount()).isEqualTo(1);
        assertThat(saved.artifactCount()).isEqualTo(1);
        assertThat(saved.groupCount()).isZero();
        assertThat(saved.candidateItemCount()).isZero();
        assertThat(saved.blockingIssueCount()).isZero();
        assertThat(saved.warningIssueCount()).isZero();
        assertThat(saved.status()).isEqualTo(FileParseRequestStatus.CREATED);
        assertThat(saved.requestedByType()).isEqualTo("SYS_USER");
        assertThat(saved.requestedById()).isEqualTo(501L);
        assertThat(saved.createdAt()).isEqualTo(NOW);

        ArgumentCaptor<SubmitAsyncJobCommand> commandCaptor = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        ArgumentCaptor<AsyncJobRequester> requesterCaptor = ArgumentCaptor.forClass(AsyncJobRequester.class);
        verify(asyncJobService).submit(commandCaptor.capture(), requesterCaptor.capture());
        SubmitAsyncJobCommand submitted = commandCaptor.getValue();
        assertThat(submitted.tenantId()).isEqualTo(7L);
        assertThat(submitted.sourceAppId()).isEqualTo(1L);
        assertThat(submitted.jobType()).isEqualTo(FileParseRequestSubmissionService.JOB_TYPE);
        assertThat(submitted.bizType()).isEqualTo("ORDER");
        assertThat(submitted.bizId()).isEqualTo("9001");
        assertThat(submitted.maxAttempts()).isEqualTo(2);
        assertThat(submitted.idempotencyKey())
                .isNotEqualTo("idem-1")
                .matches("file-parse:[0-9a-f]{64}");
        assertThat(submitted.triggerMode()).isEqualTo(AsyncJobTriggerMode.THREAD);
        assertThat(submitted.priority()).isEqualTo(3);
        assertThat(submitted.timeout()).isEqualTo(Duration.ofMinutes(5));
        assertThat(submitted.payload())
                .containsEntry("mediaIdentityContractVersion", 1)
                .containsEntry("requestId", "301")
                .containsEntry("profileCode", "invoice")
                .containsEntry("profileVersionId", "201")
                .containsEntry("profileVersionNo", 1)
                .containsEntry("businessHandlerCode", "invoice-handler")
                .containsEntry("inputFileCode", "F001")
                .containsEntry("inputDigest", DIGEST)
                .containsEntry("bizType", "ORDER")
                .containsEntry("bizId", "9001");
        assertThat(requesterCaptor.getValue())
                .isEqualTo(new AsyncJobRequester(PrincipalType.SYS_USER, 501L));
        assertThat(inputItems.findByRequestId(7L, 1L, 301L)).singleElement()
                .satisfies(item -> {
                    assertThat(item.fileCode()).isEqualTo("F001");
                    assertThat(item.itemOrder()).isZero();
                    assertThat(item.sourceKind()).isEqualTo(FileParseInputSourceKind.BOUND_FILE);
                });
        assertThat(artifacts.findByRole(7L, 1L, 301L, FileParseArtifactRole.INPUT)).singleElement()
                .satisfies(artifact -> {
                    assertThat(artifact.fileCode()).isEqualTo("F001");
                    assertThat(artifact.inputItemId()).isEqualTo(302L);
                });
    }

    @Test
    void submitsMultiInputRequestWithInputItemsInputArtifactsAndCompatiblePayload() {
        properties.setRequestTimeout(Duration.ofMinutes(5));
        properties.setStageMaxAttempts(2);
        FileParseProfileVersion version = profileVersion(FileParseProfileVersion.Status.PUBLISHED);
        profileRepository.add(version);
        when(asyncJobService.submit(any(SubmitAsyncJobCommand.class), any(AsyncJobRequester.class)))
                .thenReturn(asyncJob(401L));
        FileParseRequestSubmissionService service = service();

        SubmitFileParseRequestResult result = service.submit(new SubmitFileParseRequestCommand(
                7L,
                1L,
                "invoice",
                1,
                List.of(
                        inputCommand("F001", "client-A", "invoice-a.png", "image/png", 1024L, DIGEST, 0),
                        inputCommand("F002", "client-B", "invoice-b.pdf", "application/pdf", 2048L, SECOND_DIGEST, 1)
                ),
                "ORDER",
                "9001",
                "idem-multi",
                PrincipalType.SYS_USER,
                501L,
                3
        ));

        assertThat(result.reusedExisting()).isFalse();
        assertThat(requestRepository.saved()).singleElement()
                .satisfies(saved -> {
                    assertThat(saved.inputFileCode()).isEqualTo("F001");
                    assertThat(saved.inputDigest()).isEqualTo(DIGEST);
                    assertThat(saved.submissionMode()).isEqualTo(FileParseSubmissionMode.MULTI_FILE);
                    assertThat(saved.inputItemCount()).isEqualTo(2);
                    assertThat(saved.artifactCount()).isEqualTo(2);
                });
        assertThat(inputItems.findByRequestId(7L, 1L, result.requestId()))
                .extracting(FileParseInputItem::fileCode)
                .containsExactly("F001", "F002");
        assertThat(artifacts.findByRole(7L, 1L, result.requestId(), FileParseArtifactRole.INPUT))
                .extracting(FileParseArtifact::fileCode)
                .containsExactly("F001", "F002");

        ArgumentCaptor<SubmitAsyncJobCommand> commandCaptor = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        verify(asyncJobService).submit(commandCaptor.capture(), any(AsyncJobRequester.class));
        assertThat(commandCaptor.getValue().payload())
                .containsEntry("requestId", result.requestId().toString())
                .containsEntry("inputFileCode", "F001")
                .containsEntry("inputDigest", DIGEST)
                .containsEntry("inputItemCount", 2);
    }

    @Test
    void usesConfiguredAsyncJobTriggerModeForNewRequests() {
        properties.setRequestTriggerMode(AsyncJobTriggerMode.SCHEDULED);
        properties.setRequestTimeout(Duration.ofMinutes(5));
        properties.setStageMaxAttempts(2);
        FileParseProfileVersion version = profileVersion(FileParseProfileVersion.Status.PUBLISHED);
        profileRepository.add(version);
        when(asyncJobService.submit(any(SubmitAsyncJobCommand.class), any(AsyncJobRequester.class)))
                .thenReturn(asyncJob(401L));
        FileParseRequestSubmissionService service = service();

        service.submit(command("idem-configured-trigger"));

        ArgumentCaptor<SubmitAsyncJobCommand> commandCaptor = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        verify(asyncJobService).submit(commandCaptor.capture(), any(AsyncJobRequester.class));
        assertThat(commandCaptor.getValue().triggerMode()).isEqualTo(AsyncJobTriggerMode.SCHEDULED);
    }

    @Test
    void returnsExistingRequestForSameIdempotencyKeyWithoutSubmittingJobAgain() {
        SubmitFileParseRequestCommand replay = command("same-key");
        FileParseRequestSnapshot existing = requestSnapshot(900L, 901L, "same-key");
        profileRepository.add(profileVersion(FileParseProfileVersion.Status.PUBLISHED));
        requestRepository.save(existing);
        inputItems.save(existingInputItem(910L, existing.requestId(), replay.inputItems().get(0)));
        FileParseRequestSubmissionService service = service();

        SubmitFileParseRequestResult result = service.submit(replay);

        assertThat(result.reusedExisting()).isTrue();
        assertThat(result.requestId()).isEqualTo(900L);
        assertThat(result.asyncJobId()).isEqualTo(901L);
        assertThat(result.profileVersionId()).isEqualTo(201L);
        assertThat(result.status()).isEqualTo(FileParseRequestStatus.CREATED);
        assertThat(profileRepository.findVersionCalls()).isEqualTo(1);
        assertThat(inputItems.findByRequestId(7L, 1L, 900L)).singleElement()
                .satisfies(item -> assertThat(item.checksumSha256()).isEqualTo(DIGEST));
        assertThat(artifacts.findByRole(7L, 1L, 900L, FileParseArtifactRole.INPUT)).isEmpty();
        verifyNoInteractions(asyncJobService);
    }

    @Test
    void rejectsIdempotencyReplayWhenSecondaryInputFingerprintChanges() {
        SubmitFileParseRequestCommand accepted = multiInputCommand("same-key", SECOND_DIGEST, 1);
        FileParseRequestSnapshot existing = requestSnapshot(
                900L,
                901L,
                "same-key",
                FileParseSubmissionMode.MULTI_FILE,
                accepted.inputItems().size(),
                201L
        );
        profileRepository.add(profileVersion(FileParseProfileVersion.Status.PUBLISHED));
        requestRepository.save(existing);
        inputItems.save(existingInputItem(910L, existing.requestId(), accepted.inputItems().get(0)));
        inputItems.save(existingInputItem(911L, existing.requestId(), accepted.inputItems().get(1)));
        SubmitFileParseRequestCommand replay = multiInputCommand(
                "same-key",
                "1111111111111111111111111111111111111111111111111111111111111111",
                1
        );
        FileParseRequestSubmissionService service = service();

        assertThatThrownBy(() -> service.submit(replay))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("input item fingerprint mismatch");
        assertThat(inputItems.findByRequestId(7L, 1L, 900L)).hasSize(2);
        verifyNoInteractions(asyncJobService);
    }

    @Test
    void rejectsIdempotencyReplayWhenRequestedProfileVersionResolvesToDifferentStoredVersion() {
        SubmitFileParseRequestCommand accepted = command("same-key");
        FileParseRequestSnapshot existing = requestSnapshot(900L, 901L, "same-key");
        profileRepository.add(profileVersion(FileParseProfileVersion.Status.PUBLISHED, 2, 202L));
        requestRepository.save(existing);
        inputItems.save(existingInputItem(910L, existing.requestId(), accepted.inputItems().get(0)));
        FileParseRequestSubmissionService service = service();

        assertThatThrownBy(() -> service.submit(command("same-key", 2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("profileVersionId mismatch");
        verifyNoInteractions(asyncJobService);
    }

    @Test
    void rejectsProfileVersionThatIsNotPublished() {
        profileRepository.add(profileVersion(FileParseProfileVersion.Status.RETIRED));
        FileParseRequestSubmissionService service = service();

        assertThatThrownBy(() -> service.submit(command("idem-2")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("published");
        assertThat(requestRepository.saved()).isEmpty();
        verifyNoInteractions(asyncJobService);
    }

    private FileParseRequestSubmissionService service() {
        return new FileParseRequestSubmissionService(
                profileRepository,
                requestRepository,
                inputItems,
                artifacts,
                inputBindingPort,
                asyncJobService,
                ids,
                Clock.fixed(NOW, ZoneOffset.UTC),
                properties
        );
    }

    private SubmitFileParseRequestCommand command(String idempotencyKey) {
        return command(idempotencyKey, 1);
    }

    private SubmitFileParseRequestCommand command(String idempotencyKey, int profileVersionNo) {
        return new SubmitFileParseRequestCommand(
                7L,
                1L,
                "invoice",
                profileVersionNo,
                List.of(inputCommand("F001", "client-1", "invoice.png", "image/png", 1024L, DIGEST, 0)),
                "ORDER",
                "9001",
                idempotencyKey,
                PrincipalType.SYS_USER,
                501L,
                3
        );
    }

    private SubmitFileParseRequestCommand multiInputCommand(
            String idempotencyKey,
            String secondDigest,
            int profileVersionNo
    ) {
        return new SubmitFileParseRequestCommand(
                7L,
                1L,
                "invoice",
                profileVersionNo,
                List.of(
                        inputCommand("F001", "client-A", "invoice-a.png", "image/png", 1024L, DIGEST, 0),
                        inputCommand("F002", "client-B", "invoice-b.pdf", "application/pdf", 2048L, secondDigest, 1)
                ),
                "ORDER",
                "9001",
                idempotencyKey,
                PrincipalType.SYS_USER,
                501L,
                3
        );
    }

    private AsyncJob asyncJob(Long jobId) {
        return AsyncJob.create(
                7L,
                1L,
                jobId,
                FileParseRequestSubmissionService.JOB_TYPE,
                "ORDER",
                "9001",
                Map.of(),
                2,
                "idem-1",
                AsyncJobTriggerMode.SCHEDULED,
                3,
                Duration.ofMinutes(5),
                null,
                NOW
        );
    }

    private FileParseRequestSnapshot requestSnapshot(Long requestId, Long asyncJobId, String idempotencyKey) {
        return requestSnapshot(
                requestId,
                asyncJobId,
                idempotencyKey,
                FileParseSubmissionMode.SINGLE_FILE,
                1,
                201L
        );
    }

    private FileParseRequestSnapshot requestSnapshot(
            Long requestId,
            Long asyncJobId,
            String idempotencyKey,
            FileParseSubmissionMode submissionMode,
            int inputItemCount,
            Long profileVersionId
    ) {
        return new FileParseRequestSnapshot(
                requestId,
                7L,
                1L,
                101L,
                profileVersionId,
                "invoice",
                "invoice-handler",
                "F001",
                DIGEST,
                "ORDER",
                "9001",
                asyncJobId,
                idempotencyKey,
                submissionMode,
                null,
                inputItemCount, inputItemCount, 0, 0, 0, 0,
                FileParseRequestStatus.CREATED,
                "SYS_USER",
                501L,
                NOW,
                null,
                null,
                null,
                0L
        );
    }

    private FileParseInputItem existingInputItem(
            Long inputItemId,
            Long requestId,
            SubmitFileParseInputItemCommand input
    ) {
        return new FileParseInputItem(
                inputItemId,
                7L,
                1L,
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
                "SYS_USER",
                501L,
                NOW
        );
    }

    private SubmitFileParseInputItemCommand inputCommand(
            String fileCode,
            String clientFileId,
            String safeFilename,
            String contentType,
            long sizeBytes,
            String checksumSha256,
            int itemOrder
    ) {
        return new SubmitFileParseInputItemCommand(
                fileCode,
                clientFileId,
                safeFilename,
                contentType,
                sizeBytes,
                checksumSha256,
                itemOrder,
                FileParseInputSourceKind.BOUND_FILE
        );
    }

    private FileParseProfileVersion profileVersion(FileParseProfileVersion.Status status) {
        return profileVersion(status, 1, 201L);
    }

    private FileParseProfileVersion profileVersion(
            FileParseProfileVersion.Status status,
            int versionNo,
            Long profileVersionId
    ) {
        FileParseProfileDefinition definition = new FileParseProfileDefinition(
                1L,
                "invoice",
                "Invoice Parser",
                versionNo,
                "invoice-handler",
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 1, 1000),
                List.of(new FileParseProfileDefinition.StageDefinition(
                        FileParseStageCode.INPUT_VALIDATE,
                        "builtin.input-validate",
                        "1",
                        "local-only-v1",
                        100,
                        false,
                        Map.of()
                )),
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "object"),
                new FileParseProfileDefinition.QualityPolicy(80),
                new FileParseProfileDefinition.ReviewPolicy(true),
                new FileParseProfileDefinition.RetentionPolicy(7)
        );
        return new FileParseProfileVersion(
                profileVersionId,
                101L,
                definition.appId(),
                definition.profileCode(),
                definition.versionNo(),
                definition.businessHandlerCode(),
                status,
                definition.inputPolicy(),
                definition.stages(),
                definition.outputSchema(),
                definition.qualityPolicy(),
                definition.reviewPolicy(),
                definition.retentionPolicy(),
                DIGEST
        );
    }

    private static final class InMemoryProfileRepository implements FileParseProfileRepository {
        @Override public java.util.List<HistoryVersion> pageHistory(Long appId, Long profileId, String code, int offset, int limit) {
            throw new UnsupportedOperationException("Native history tested with PostgreSQL");
        }
        @Override public long countHistory(Long appId, Long profileId) {
            throw new UnsupportedOperationException("Native history tested with PostgreSQL");
        }
        @Override public java.util.Optional<HistoryVersion> findHistoryVersion(Long appId, Long profileId, String code, Long id) {
            throw new UnsupportedOperationException("Native history tested with PostgreSQL");
        }


        private final Map<String, FileParseProfileVersion> versions = new LinkedHashMap<>();
        private int findVersionCalls;

        void add(FileParseProfileVersion version) {
            versions.put(versionKey(version.appId(), version.profileCode(), version.versionNo()), version);
        }

        int findVersionCalls() {
            return findVersionCalls;
        }

        @Override
        public Optional<FileParseProfile> findProfile(Long appId, String profileCode) {
            return Optional.empty();
        }

        @Override
        public Optional<FileParseProfileVersion> findVersion(Long appId, String profileCode, int versionNo) {
            findVersionCalls++;
            return Optional.ofNullable(versions.get(versionKey(appId, profileCode, versionNo)));
        }

        @Override
        public FileParseProfileVersion savePublishedSnapshot(
                FileParseProfile profile,
                FileParseProfileVersion version
        , io.saasforge.fileparsing.port.FileParseProfilePublication publication, java.time.Instant now) {
            throw new UnsupportedOperationException("not needed by request submission tests");
        }

        private static String versionKey(Long appId, String profileCode, int versionNo) {
            return appId + "/" + profileCode + "/" + versionNo;
        }

        @Override
        public io.saasforge.fileparsing.port.FileParseProfileRepository.StoredVersion insertDraftProfile(
            io.saasforge.fileparsing.core.profile.FileParseProfile profile,
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion version,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: insertDraftProfile");
        }

        @Override
        public io.saasforge.fileparsing.port.FileParseProfileRepository.StoredVersion insertDraftVersion(
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion version,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: insertDraftVersion");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.core.profile.FileParseProfileVersion> findCurrentPublishedVersion(Long appId, String profileCode) {
            throw new AssertionError("Unused repository capability: findCurrentPublishedVersion");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.core.profile.FileParseProfileVersion> findVersionById(Long appId, Long profileVersionId) {
            throw new AssertionError("Unused repository capability: findVersionById");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseProfileRepository.StoredProfile> listStoredProfiles(Long appId) {
            throw new AssertionError("Unused repository capability: listStoredProfiles");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseProfileRepository.StoredProfile> findStoredProfile(Long appId, String profileCode) {
            throw new AssertionError("Unused repository capability: findStoredProfile");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseProfileRepository.StoredVersion> listStoredVersions(Long appId, Long profileId, String profileCode) {
            throw new AssertionError("Unused repository capability: listStoredVersions");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseProfileRepository.StoredVersion> findDraftVersion(Long appId, Long profileId, String profileCode) {
            throw new AssertionError("Unused repository capability: findDraftVersion");
        }

        @Override
        public boolean updateDraftVersion(
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion version,
            long expectedRowVersionNo,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: updateDraftVersion");
        }

        @Override
        public boolean publishDraftVersion(
            io.saasforge.fileparsing.core.profile.FileParseProfile profile,
            io.saasforge.fileparsing.core.profile.FileParseProfileVersion version,
            long expectedVersionRowVersionNo,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: publishDraftVersion");
        }

        @Override
        public boolean updateProfileStatus(
            Long appId,
            String profileCode,
            io.saasforge.fileparsing.core.profile.FileParseProfile.Status status,
            long expectedProfileRowVersionNo,
            Long actorUserId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: updateProfileStatus");
        }
}

    private static final class InMemoryRequestRepository implements FileParseRequestRepository {

        private final Map<String, FileParseRequestSnapshot> byIdempotencyKey = new LinkedHashMap<>();
        private final List<FileParseRequestSnapshot> saved = new ArrayList<>();

        List<FileParseRequestSnapshot> saved() {
            return List.copyOf(saved);
        }

        @Override
        public void save(FileParseRequestSnapshot request) {
            saved.add(request);
            byIdempotencyKey.put(idempotencyKey(
                    request.tenantId(),
                    request.sourceAppId(),
                    request.profileCode(),
                    request.idempotencyKey()
            ), request);
        }

        @Override
        public Optional<FileParseRequest> findById(Long tenantId, Long sourceAppId, Long requestId) {
            return Optional.empty();
        }

        @Override
        public Optional<FileParseRequest> findByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId) {
            return Optional.empty();
        }

        @Override
        public Optional<FileParseRequest> findByIdempotencyKey(
                Long tenantId,
                Long sourceAppId,
                String profileCode,
                String idempotencyKey
        ) {
            return findSnapshotByIdempotencyKey(tenantId, sourceAppId, profileCode, idempotencyKey)
                    .map(snapshot -> FileParseRequest.rehydrate(
                            snapshot.requestId(),
                            snapshot.status(),
                            snapshot.versionNo()
                    ));
        }

        @Override
        public Optional<FileParseRequestSnapshot> findSnapshotByIdempotencyKey(
                Long tenantId,
                Long sourceAppId,
                String profileCode,
                String idempotencyKey
        ) {
            return Optional.ofNullable(byIdempotencyKey.get(idempotencyKey(
                    tenantId,
                    sourceAppId,
                    profileCode,
                    idempotencyKey
            )));
        }

        @Override
        public boolean compareAndSetStatus(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                long expectedVersionNo,
                FileParseRequestStatus nextStatus,
                Instant now
        ) {
            return false;
        }

        private static String idempotencyKey(Long tenantId, Long sourceAppId, String profileCode, String idempotencyKey) {
            return tenantId + "/" + sourceAppId + "/" + profileCode + "/" + idempotencyKey;
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> findStatusSnapshots(
            Long tenantId, Long sourceAppId, String profileCode, String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope, java.util.List<Long> requestIds
    ) {
            throw new AssertionError("Unused repository capability: findStatusSnapshots");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseRequestSnapshot> findSnapshotById(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: findSnapshotById");
        }

        @Override
        public java.util.Optional<io.saasforge.fileparsing.port.FileParseRequestSnapshot> findSnapshotByIdForUpdate(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: findSnapshotByIdForUpdate");
        }

        @Override
        public boolean markDetailStatusRevealed(Long tenantId, Long sourceAppId, Long requestId) {
            throw new AssertionError("Unused repository capability: markDetailStatusRevealed");
        }

        @Override
        public boolean resetForRetry(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: resetForRetry");
        }

        @Override
        public boolean compareAndSetStatus(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            io.saasforge.fileparsing.core.request.FileParseRequestStatus nextStatus,
            Long activeCheckpointId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetStatus");
        }

        @Override
        public boolean compareAndSetState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            io.saasforge.fileparsing.core.request.FileParseRequestStatus nextStatus,
            io.saasforge.fileparsing.core.stage.FileParseStageCode currentStageCode,
            Long activeCheckpointId,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetState");
        }

        @Override
        public boolean compareAndSetState(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            long expectedVersionNo,
            io.saasforge.fileparsing.core.request.FileParseRequestStatus nextStatus,
            io.saasforge.fileparsing.core.stage.FileParseStageCode currentStageCode,
            Long activeCheckpointId,
            int artifactCount,
            int groupCount,
            int candidateItemCount,
            int blockingIssueCount,
            int warningIssueCount,
            java.time.Instant now
    ) {
            throw new AssertionError("Unused repository capability: compareAndSetState");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public long countByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses
    ) {
            throw new AssertionError("Unused repository capability: countByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.port.FileParseRequestSnapshot> pageByScope(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String keyword,
            String bizId,
            io.saasforge.fileparsing.core.business.FileParseBusinessReadScope scope,
            java.util.List<io.saasforge.fileparsing.core.request.FileParseRequestStatus> statuses,
            int offset,
            int limit
    ) {
            throw new AssertionError("Unused repository capability: pageByScope");
        }
}

    private static final class InMemoryInputItemRepository implements FileParseInputItemRepository {

        private final List<FileParseInputItem> saved = new ArrayList<>();

        @Override
        public void save(FileParseInputItem item) {
            saved.add(item);
        }

        @Override
        public List<FileParseInputItem> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return saved.stream()
                    .filter(item -> item.tenantId().equals(tenantId))
                    .filter(item -> item.sourceAppId().equals(sourceAppId))
                    .filter(item -> item.requestId().equals(requestId))
                    .sorted(java.util.Comparator.comparingInt(FileParseInputItem::itemOrder))
                    .toList();
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.core.workspace.FileParseInputItem> findByRequestIds(Long tenantId, Long sourceAppId, java.util.List<Long> requestIds) {
            throw new AssertionError("Unused repository capability: findByRequestIds");
        }
}

    private static final class InMemoryArtifactRepository implements FileParseArtifactRepository {

        private final List<FileParseArtifact> saved = new ArrayList<>();

        @Override
        public void save(FileParseArtifact artifact) {
            saved.add(artifact);
        }

        @Override
        public List<FileParseArtifact> findByRequestId(Long tenantId, Long sourceAppId, Long requestId) {
            return saved.stream()
                    .filter(artifact -> artifact.tenantId().equals(tenantId))
                    .filter(artifact -> artifact.sourceAppId().equals(sourceAppId))
                    .filter(artifact -> artifact.requestId().equals(requestId))
                    .toList();
        }

        @Override
        public List<FileParseArtifact> findByRole(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                FileParseArtifactRole role
        ) {
            return findByRequestId(tenantId, sourceAppId, requestId).stream()
                    .filter(artifact -> artifact.artifactRole() == role)
                    .toList();
        }

        @Override
        public java.util.List<io.saasforge.fileparsing.core.workspace.FileParseArtifact> findByRequestIds(Long tenantId, Long sourceAppId, java.util.List<Long> requestIds) {
            throw new AssertionError("Unused repository capability: findByRequestIds");
        }
}

    private static final class NoopInputBindingPort implements FileParseInputBindingPort {

        @Override
        public FileParseSourceInputDescriptor describeSourceInput(DescribeFileParseSourceInputCommand command) {
            throw new UnsupportedOperationException("not needed by request submission tests");
        }

        @Override
        public void attachProcessingInput(AttachFileParseInputBindingCommand command) {
        }

        @Override
        public io.saasforge.fileparsing.port.FileParseSourceInputContent readSourceInputContent(io.saasforge.fileparsing.port.ReadFileParseSourceInputContentCommand command) {
            throw new AssertionError("Unused repository capability: readSourceInputContent");
        }

        @Override
        public io.saasforge.fileparsing.port.FileParseSourceInputDescriptor createSourceInput(io.saasforge.fileparsing.port.CreateFileParseSourceInputCommand command) {
            throw new AssertionError("Unused repository capability: createSourceInput");
        }
}

    private static final class SequentialIdSupplier implements Supplier<Long> {

        private long nextId;

        SequentialIdSupplier(long nextId) {
            this.nextId = nextId;
        }

        @Override
        public Long get() {
            return nextId++;
        }
    }
}
