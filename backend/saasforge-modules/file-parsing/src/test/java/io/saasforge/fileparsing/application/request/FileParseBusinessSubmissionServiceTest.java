package io.saasforge.fileparsing.application.request;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.business.BusinessAdoptionResult;
import io.saasforge.fileparsing.core.business.BusinessMatchResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessAction;
import io.saasforge.fileparsing.core.business.FileParseBusinessContext;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadCriteria;
import io.saasforge.fileparsing.core.business.FileParseBusinessReadScope;
import io.saasforge.fileparsing.core.business.FileParseBusinessReference;
import io.saasforge.fileparsing.core.business.FileParseCandidateView;
import io.saasforge.fileparsing.core.business.FileParseReviewedCandidate;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.core.business.FileParseSubmissionAuthorization;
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
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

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
import static org.mockito.Mockito.when;

class FileParseBusinessSubmissionServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-24T00:00:00Z");
    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String SECOND_DIGEST =
            "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789";

    private final InMemoryAsyncJobRepository asyncJobs = new InMemoryAsyncJobRepository();
    private final AsyncJobService asyncJobService = new AsyncJobService(
            asyncJobs,
            new SequentialIdSupplier(401L),
            Clock.fixed(NOW, ZoneOffset.UTC)
    , controlledThreadTrigger());
    private final InMemoryProfileRepository profileRepository = new InMemoryProfileRepository();
    private final InMemoryRequestRepository requestRepository = new InMemoryRequestRepository();
    private final InMemoryInputItemRepository inputItems = new InMemoryInputItemRepository();
    private final InMemoryArtifactRepository artifacts = new InMemoryArtifactRepository();
    private final CapturingBusinessHandler businessHandler = new CapturingBusinessHandler();
    private final CapturingInputBindingPort inputBindingPort = new CapturingInputBindingPort();
    private final Supplier<Long> ids = new SequentialIdSupplier(301L);
    private final FileParsingProperties properties = new FileParsingProperties();

    private static io.saasforge.asynctask.port.AsyncJobTrigger controlledThreadTrigger() {
        var trigger = org.mockito.Mockito.mock(io.saasforge.asynctask.port.AsyncJobTrigger.class);
        org.mockito.Mockito.when(trigger.supports(io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD))
                .thenReturn(true);
        return trigger;
    }

    @Test
    void deniedBusinessAccessPreventsUrlLookupDownloadAndUpload() {
        profileRepository.addCurrent(profileVersion(FileParseProfileVersion.Status.PUBLISHED));
        businessHandler.denyAccess = true;
        var sources = mock(io.saasforge.fileparsing.port.FileParseSourceIntakePort.class);
        var downloader = mock(io.saasforge.fileparsing.port.FileParseUrlDownloader.class);
        var urlService = new io.saasforge.fileparsing.application.source.FileParseUrlSubmissionService(profileRepository,
                new FileParseBusinessHandlerRegistry(List.of(businessHandler)), sources, downloader, service());
        var command = new io.saasforge.fileparsing.application.source.SubmitUrlFileParseCommand(securityContext(), "invoice",
                new FileParseBusinessReference("ORDER", "9001"), "url-idem", "imported.png", java.net.URI.create("https://registered.example/source?signature=credential"));
        assertThatThrownBy(() -> urlService.submit(command)).isInstanceOf(SecurityException.class);
        org.mockito.Mockito.verifyNoInteractions(sources, downloader);
    }

    @Test
    void urlImportJoinsAuthorizedSubmissionAndRetryReusesDurableSourceWithoutSignedUrl() {
        profileRepository.addCurrent(profileVersion(FileParseProfileVersion.Status.PUBLISHED));
        byte[] bytes = "native-source".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String digest = io.saasforge.common.crypto.Sha256Digests.bytes(bytes);
        var descriptor = new FileParseSourceInputDescriptor("F001", "imported.png", "image/png", bytes.length, digest);
        inputBindingPort.sourceInput = descriptor;
        var downloader = mock(io.saasforge.fileparsing.adapter.source.HttpFileParseUrlDownloader.class);
        when(downloader.download(any())).thenReturn(new io.saasforge.fileparsing.adapter.source.HttpFileParseUrlDownloader.Download("image/png", bytes));
        var imports = new java.util.ArrayList<io.saasforge.fileparsing.port.CreateFileParseSourceInputCommand>();
        var sources = new io.saasforge.fileparsing.port.FileParseSourceIntakePort() {
            public Optional<FileParseSourceInputDescriptor> findExisting(SecurityContext context, FileParseSourceBinding binding, String key) {
                return imports.isEmpty() ? Optional.empty() : Optional.of(descriptor);
            }
            public FileParseSourceInputDescriptor create(io.saasforge.fileparsing.port.CreateFileParseSourceInputCommand command) {
                imports.add(command); return descriptor;
            }
        };
        var urlService = new io.saasforge.fileparsing.application.source.FileParseUrlSubmissionService(profileRepository,
                new FileParseBusinessHandlerRegistry(List.of(businessHandler)), sources, downloader, service());
        var command = new io.saasforge.fileparsing.application.source.SubmitUrlFileParseCommand(securityContext(), "invoice",
                new FileParseBusinessReference("ORDER", "9001"), "url-idem", "imported.png",
                java.net.URI.create("https://registered.example/source?signature=credential"));
        var first = urlService.submit(command);
        var retry = urlService.submit(command);
        assertThat(first.requestId()).isEqualTo(retry.requestId());
        assertThat(retry.reusedExisting()).isTrue();
        assertThat(imports).hasSize(1);
        assertThat(imports.getFirst().sourceBinding()).isEqualTo(new FileParseSourceBinding("ORDER", "9001", "PRIMARY_DOC"));
        assertThat(imports.getFirst().context().appId()).isEqualTo(1L);
        assertThat(imports.getFirst().checksumSha256()).isEqualTo(digest);
        assertThat(asyncJobs.findById(first.asyncJobId()).orElseThrow().payload().toString()).doesNotContain("credential", "signature", "registered.example");
        assertThat(command.toString()).doesNotContain("credential", "signature");
        org.mockito.Mockito.verify(downloader, org.mockito.Mockito.times(1)).download(any());
    }

    @Test
    void submitsAuthorizedBusinessFileAndAttachesProcessingInputBinding() {
        profileRepository.addCurrent(profileVersion(FileParseProfileVersion.Status.PUBLISHED));
        inputBindingPort.sourceInput = new FileParseSourceInputDescriptor(
                "F001",
                "invoice.png",
                "image/png",
                1024L,
                DIGEST
        );
        FileParseBusinessSubmissionService service = service();

        SubmitFileParseRequestResult result = service.submit(new SubmitBusinessFileParseCommand(
                securityContext(),
                "invoice",
                List.of(boundInput("F001", "client-file-A", 0)),
                new FileParseBusinessReference("ORDER", "9001"),
                "idem-1",
                3
        ));

        assertThat(result.reusedExisting()).isFalse();
        assertThat(result.requestId()).isEqualTo(301L);
        assertThat(result.asyncJobId()).isEqualTo(401L);
        assertThat(businessHandler.authorizedContext)
                .isEqualTo(new FileParseBusinessContext(1L, 7L, 501L, "601", "trace-1"));
        assertThat(businessHandler.authorizedReference)
                .isEqualTo(new FileParseBusinessReference("ORDER", "9001"));
        assertThat(businessHandler.authorizedFileCode).isEqualTo("F001");
        assertThat(inputBindingPort.describeCommand)
                .isEqualTo(new DescribeFileParseSourceInputCommand(
                        7L, 1L,
                        "F001",
                        new FileParseSourceBinding("ORDER", "9001", "PRIMARY_DOC")
                ));
        assertThat(inputBindingPort.attachCommand)
                .isEqualTo(new AttachFileParseInputBindingCommand(
                        7L,
                        1L,
                        301L,
                        "F001",
                        new FileParseSourceBinding("ORDER", "9001", "PRIMARY_DOC")
                ));
        assertThat(requestRepository.saved()).singleElement()
                .satisfies(saved -> {
                    assertThat(saved.tenantId()).isEqualTo(7L);
                    assertThat(saved.sourceAppId()).isEqualTo(1L);
                    assertThat(saved.profileCode()).isEqualTo("invoice");
                    assertThat(saved.profileVersionId()).isEqualTo(201L);
                    assertThat(saved.businessHandlerCode()).isEqualTo("invoice-handler");
                    assertThat(saved.inputFileCode()).isEqualTo("F001");
                    assertThat(saved.inputDigest()).isEqualTo(DIGEST);
                    assertThat(saved.bizType()).isEqualTo("ORDER");
                    assertThat(saved.bizId()).isEqualTo("9001");
                    assertThat(saved.inputItemCount()).isEqualTo(1);
                    assertThat(saved.artifactCount()).isEqualTo(1);
                    assertThat(saved.requestedByType()).isEqualTo("SYS_USER");
                    assertThat(saved.requestedById()).isEqualTo(501L);
                });
        assertThat(inputItems.findByRequestId(7L, 1L, result.requestId())).hasSize(1);
        assertThat(artifacts.findByRole(7L, 1L, result.requestId(), FileParseArtifactRole.INPUT)).hasSize(1);
    }

    @Test
    void businessSubmissionCreatesRequestInputItemsAndInputArtifactsInOneTransaction() {
        profileRepository.addCurrent(profileVersion(FileParseProfileVersion.Status.PUBLISHED));
        inputBindingPort.sourceInputs.put("F001", new FileParseSourceInputDescriptor(
                "F001",
                "file-A.pdf",
                "application/pdf",
                1024L,
                DIGEST
        ));
        inputBindingPort.sourceInputs.put("F002", new FileParseSourceInputDescriptor(
                "F002",
                "file-B.pdf",
                "application/pdf",
                2048L,
                SECOND_DIGEST
        ));
        FileParseBusinessSubmissionService service = service();

        SubmitFileParseRequestResult result = service.submit(new SubmitBusinessFileParseCommand(
                securityContext(),
                "invoice",
                List.of(
                        boundInput("F001", "client-file-A", 0),
                        boundInput("F002", "client-file-B", 1)
                ),
                new FileParseBusinessReference("ORDER", "9001"),
                "idem-1"
        ));

        assertThat(inputItems.findByRequestId(7L, 1L, result.requestId())).hasSize(2);
        assertThat(artifacts.findByRole(7L, 1L, result.requestId(), FileParseArtifactRole.INPUT)).hasSize(2);
        assertThat(asyncJobs.findById(result.asyncJobId()).orElseThrow().payload())
                .containsEntry("requestId", result.requestId().toString());
        assertThat(requestRepository.saved()).singleElement()
                .satisfies(saved -> {
                    assertThat(saved.submissionMode()).isEqualTo(FileParseSubmissionMode.MULTI_FILE);
                    assertThat(saved.inputItemCount()).isEqualTo(2);
                    assertThat(saved.artifactCount()).isEqualTo(2);
                });
        assertThat(inputBindingPort.attachCommands)
                .extracting(AttachFileParseInputBindingCommand::fileCode)
                .containsExactly("F001", "F002");
    }

    @Test
    void businessSubmissionLeavesNoRowsOrJobWhenSecondInputBindingAuthorizationFails() {
        profileRepository.addCurrent(profileVersion(FileParseProfileVersion.Status.PUBLISHED));
        inputBindingPort.sourceInputs.put("F001", new FileParseSourceInputDescriptor(
                "F001",
                "file-A.pdf",
                "application/pdf",
                1024L,
                DIGEST
        ));
        inputBindingPort.failDescribeFileCode = "F002";
        FileParseBusinessSubmissionService service = service();

        assertThatThrownBy(() -> service.submit(new SubmitBusinessFileParseCommand(
                securityContext(),
                "invoice",
                List.of(
                        boundInput("F001", "client-file-A", 0),
                        boundInput("F002", "client-file-B", 1)
                ),
                new FileParseBusinessReference("ORDER", "9001"),
                "idem-rollback"
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("input binding authorization failed");

        assertThat(requestRepository.saved()).isEmpty();
        assertThat(inputItems.findByRequestId(7L, 1L, 301L)).isEmpty();
        assertThat(artifacts.findByRole(7L, 1L, 301L, FileParseArtifactRole.INPUT)).isEmpty();
        assertThat(asyncJobs.findById(401L)).isEmpty();
        assertThat(inputBindingPort.attachCommands).isEmpty();
    }

    @Test
    void rejectsBusinessHandlerReplacingRequestedFileCode() {
        profileRepository.addCurrent(profileVersion(FileParseProfileVersion.Status.PUBLISHED));
        businessHandler.authorizedFileCodeOverride = "F999";
        inputBindingPort.sourceInput = new FileParseSourceInputDescriptor(
                "F999",
                "invoice.png",
                "image/png",
                1024L,
                DIGEST
        );
        FileParseBusinessSubmissionService service = service();

        assertThatThrownBy(() -> service.submit(new SubmitBusinessFileParseCommand(
                securityContext(),
                "invoice",
                List.of(boundInput("F001", "client-file-A", 0)),
                new FileParseBusinessReference("ORDER", "9001"),
                "idem-1",
                3
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("fileCode");
        assertThat(inputBindingPort.describeCommand).isNull();
        assertThat(inputBindingPort.attachCommand).isNull();
        assertThat(requestRepository.saved()).isEmpty();
    }

    @Test
    void rejectsBusinessHandlerReplacingRequestedBusinessReference() {
        profileRepository.addCurrent(profileVersion(FileParseProfileVersion.Status.PUBLISHED));
        businessHandler.authorizedReferenceOverride = new FileParseBusinessReference("ORDER", "9999");
        inputBindingPort.sourceInput = new FileParseSourceInputDescriptor(
                "F001",
                "invoice.png",
                "image/png",
                1024L,
                DIGEST
        );
        FileParseBusinessSubmissionService service = service();

        assertThatThrownBy(() -> service.submit(new SubmitBusinessFileParseCommand(
                securityContext(),
                "invoice",
                List.of(boundInput("F001", "client-file-A", 0)),
                new FileParseBusinessReference("ORDER", "9001"),
                "idem-1",
                3
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("businessReference");
        assertThat(inputBindingPort.describeCommand).isNull();
        assertThat(inputBindingPort.attachCommand).isNull();
        assertThat(requestRepository.saved()).isEmpty();
    }

    @Test
    void rejectsExistingIdempotentRequestForDifferentInputFile() {
        profileRepository.addCurrent(profileVersion(FileParseProfileVersion.Status.PUBLISHED));
        requestRepository.save(requestSnapshot(900L, 901L, "idem-1", "F999", DIGEST, "ORDER", "9001"));
        inputBindingPort.sourceInput = new FileParseSourceInputDescriptor(
                "F001",
                "invoice.png",
                "image/png",
                1024L,
                DIGEST
        );
        FileParseBusinessSubmissionService service = service();

        assertThatThrownBy(() -> service.submit(new SubmitBusinessFileParseCommand(
                securityContext(),
                "invoice",
                List.of(boundInput("F001", "client-file-A", 0)),
                new FileParseBusinessReference("ORDER", "9001"),
                "idem-1",
                3
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("idempotent")
                .hasMessageContaining("inputFileCode");
        assertThat(inputBindingPort.attachCommand).isNull();
    }

    @Test
    void rejectsSourceInputDescriptorReplacingAuthorizedFileCode() {
        profileRepository.addCurrent(profileVersion(FileParseProfileVersion.Status.PUBLISHED));
        inputBindingPort.sourceInput = new FileParseSourceInputDescriptor(
                "F999",
                "invoice.png",
                "image/png",
                1024L,
                DIGEST
        );
        FileParseBusinessSubmissionService service = service();

        assertThatThrownBy(() -> service.submit(new SubmitBusinessFileParseCommand(
                securityContext(),
                "invoice",
                List.of(boundInput("F001", "client-file-A", 0)),
                new FileParseBusinessReference("ORDER", "9001"),
                "idem-1",
                3
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("source input fileCode");
        assertThat(inputBindingPort.attachCommand).isNull();
        assertThat(requestRepository.saved()).isEmpty();
    }

    private FileParseBusinessSubmissionService service() {
        FileParseRequestSubmissionService submissionService = new FileParseRequestSubmissionService(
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
        return new FileParseBusinessSubmissionService(
                profileRepository,
                new FileParseBusinessHandlerRegistry(List.of(businessHandler)),
                inputBindingPort,
                submissionService,
                requestRepository
        );
    }

    private SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(7L, "tenant-7", "PLATFORM", "Tenant 7", 0L),
                new AppContext(1L, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Ada", "INTERNAL"),
                Set.of("FINANCE"),
                Set.of("file-parse:submit"),
                List.of(),
                "trace-1"
        ).withSessionId(601L);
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
                "async-idem-1",
                AsyncJobTriggerMode.SCHEDULED,
                3,
                Duration.ofMinutes(10),
                null,
                NOW
        );
    }

    private SubmitFileParseInputItemCommand boundInput(String fileCode, String clientFileId, int itemOrder) {
        return new SubmitFileParseInputItemCommand(
                fileCode,
                clientFileId,
                fileCode + ".pdf",
                "application/pdf",
                0L,
                DIGEST,
                itemOrder,
                FileParseInputSourceKind.BOUND_FILE
        );
    }

    private FileParseProfileVersion profileVersion(FileParseProfileVersion.Status status) {
        FileParseProfileDefinition definition = new FileParseProfileDefinition(
                1L,
                "invoice",
                "Invoice Parser",
                2,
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
                201L,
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

    private FileParseRequestSnapshot requestSnapshot(
            Long requestId,
            Long asyncJobId,
            String idempotencyKey,
            String inputFileCode,
            String inputDigest,
            String bizType,
            String bizId
    ) {
        return new FileParseRequestSnapshot(
                requestId,
                7L,
                1L,
                101L,
                201L,
                "invoice",
                "invoice-handler",
                inputFileCode,
                inputDigest,
                bizType,
                bizId,
                asyncJobId,
                idempotencyKey,
                FileParseSubmissionMode.SINGLE_FILE,
                null,
                0, 0, 0, 0, 0, 0,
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

    private static final class CapturingBusinessHandler implements FileParseBusinessHandler {
        private boolean denyAccess;

        private FileParseBusinessContext authorizedContext;
        private FileParseBusinessReference authorizedReference;
        private String authorizedFileCode;
        private String authorizedFileCodeOverride;
        private FileParseBusinessReference authorizedReferenceOverride;

        @Override
        public String handlerCode() {
            return "invoice-handler";
        }

        @Override
        public FileParseSourceBinding authorizeSourceImport(FileParseBusinessContext context, FileParseBusinessReference reference) {
            requireAccess(context, reference, FileParseBusinessAction.OPERATE);
            return new FileParseSourceBinding(reference.bizType(), reference.bizId(), "PRIMARY_DOC");
        }

        @Override
        public FileParseSubmissionAuthorization authorizeSubmission(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                String fileCode
        ) {
            authorizedContext = context;
            authorizedReference = reference;
            authorizedFileCode = fileCode;
            FileParseBusinessReference returnedReference = authorizedReferenceOverride == null
                    ? reference
                    : authorizedReferenceOverride;
            return new FileParseSubmissionAuthorization(
                    authorizedFileCodeOverride == null ? fileCode : authorizedFileCodeOverride,
                    returnedReference,
                    new FileParseSourceBinding(returnedReference.bizType(), returnedReference.bizId(), "PRIMARY_DOC")
            );
        }

        @Override
        public FileParseBusinessReadScope resolveReadScope(
                FileParseBusinessContext context,
                FileParseBusinessAction action,
                FileParseBusinessReadCriteria criteria
        ) {
            return FileParseBusinessReadScope.all();
        }

        @Override
        public void requireAccess(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                FileParseBusinessAction action
        ) {
            if (denyAccess) throw new SecurityException("business access denied");
        }

        @Override
        public BusinessMatchResult match(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                FileParseCandidateView candidate
        ) {
            return BusinessMatchResult.unmatched(List.of());
        }

        @Override
        public BusinessValidationResult validate(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                FileParseCandidateView candidate
        ) {
            return BusinessValidationResult.valid();
        }

        @Override
        public BusinessAdoptionResult adopt(
                FileParseBusinessContext context,
                FileParseBusinessReference reference,
                FileParseReviewedCandidate candidate
        ) {
            return new BusinessAdoptionResult("accepted", "accepted", null);
        }
    }

    private static final class CapturingInputBindingPort implements FileParseInputBindingPort {

        private final Map<String, FileParseSourceInputDescriptor> sourceInputs = new LinkedHashMap<>();
        private final List<AttachFileParseInputBindingCommand> attachCommands = new ArrayList<>();
        private FileParseSourceInputDescriptor sourceInput;
        private DescribeFileParseSourceInputCommand describeCommand;
        private AttachFileParseInputBindingCommand attachCommand;
        private String failDescribeFileCode;

        @Override
        public FileParseSourceInputDescriptor describeSourceInput(DescribeFileParseSourceInputCommand command) {
            describeCommand = command;
            if (command.fileCode().equals(failDescribeFileCode)) {
                throw new IllegalStateException("input binding authorization failed for " + command.fileCode());
            }
            FileParseSourceInputDescriptor sourceInputByFileCode = sourceInputs.get(command.fileCode());
            if (sourceInputByFileCode != null) {
                return sourceInputByFileCode;
            }
            return sourceInput;
        }

        @Override
        public void attachProcessingInput(AttachFileParseInputBindingCommand command) {
            attachCommand = command;
            attachCommands.add(command);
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


        private FileParseProfileVersion current;

        void addCurrent(FileParseProfileVersion version) {
            current = version;
        }

        @Override
        public Optional<FileParseProfile> findProfile(Long appId, String profileCode) {
            return Optional.empty();
        }

        @Override
        public Optional<FileParseProfileVersion> findCurrentPublishedVersion(Long appId, String profileCode) {
            if (current != null && current.appId().equals(appId) && current.profileCode().equals(profileCode)) {
                return Optional.of(current);
            }
            return Optional.empty();
        }

        @Override
        public Optional<FileParseProfileVersion> findVersion(Long appId, String profileCode, int versionNo) {
            if (current != null
                    && current.appId().equals(appId)
                    && current.profileCode().equals(profileCode)
                    && current.versionNo() == versionNo) {
                return Optional.of(current);
            }
            return Optional.empty();
        }

        @Override
        public FileParseProfileVersion savePublishedSnapshot(
                FileParseProfile profile,
                FileParseProfileVersion version
        , io.saasforge.fileparsing.port.FileParseProfilePublication publication, java.time.Instant now) {
            throw new UnsupportedOperationException("not needed by business submission tests");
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

    private static final class InMemoryAsyncJobRepository implements AsyncJobRepository {
        @Override
        public boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            throw new AssertionError("optimistic update is not expected in this fixture");
        }


        private final Map<Long, AsyncJob> byId = new LinkedHashMap<>();
        private final Map<String, AsyncJob> byIdempotencyKey = new LinkedHashMap<>();

        @Override
        public void insert(AsyncJob job) {
            byId.put(job.jobId(), job);
            if (job.idempotencyKey() != null) {
                byIdempotencyKey.put(job.executionScope() + "/" + job.tenantId() + "/" + job.sourceAppId() + "/" + job.idempotencyKey(), job);
            }
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return Optional.ofNullable(byId.get(jobId));
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return findById(jobId)
                    .filter(job -> job.tenantId().equals(tenantId));
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope scope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return Optional.ofNullable(byIdempotencyKey.get(scope + "/" + tenantId + "/" + sourceAppId + "/" + idempotencyKey));
        }

        @Override
        public Optional<AsyncJob> findNextRunnable(Instant now) {
            return Optional.empty();
        }

        @Override
        public List<AsyncJob> findRunnable(Instant now, int limit) {
            return List.of();
        }

        @Override
        public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return List.of();
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(
            Long tenantId,
            Long sourceAppId,
            String jobType,
            String bizType,
            String bizId
    ) {
            return java.util.Optional.empty();
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(
            Long tenantId,
            String jobType,
            String bizType,
            java.util.Collection<String> bizIds
    ) {
            return java.util.List.of();
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) {
            throw new AssertionError("Unused async capability: findRunnableAfter");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimRunnable");
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) {
            throw new AssertionError("Unused async capability: claimById");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimWaitingTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimRunningTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: claimQueuedTimedOut");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage page(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            throw new AssertionError("Unused async capability: page");
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) {
            return page(query);
        }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) {
            throw new AssertionError("Unused async capability: pageByJobTypes");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(
            Long tenantId,
            Long sourceAppId,
            java.util.Set<String> jobTypes,
            java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses,
            java.time.Instant cutoff,
            java.time.Instant cursorAt,
            Long cursorId,
            int limit,
            Long excludedJobId
    ) {
            throw new AssertionError("Unused async capability: findRetentionCandidates");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findRunningTimedOut");
        }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused async capability: deleteIfVersionMatches");
        }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) {
            throw new AssertionError("Unused async capability: deletePlatformIfVersionMatches");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findWaitingInputTimedOut");
        }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingCallbackTimedOut(java.time.Instant now, int limit) {
            throw new AssertionError("Unused async capability: findWaitingCallbackTimedOut");
        }
}

    private static final class InMemoryRequestRepository implements FileParseRequestRepository {

        private final Map<String, FileParseRequestSnapshot> byIdempotencyKey = new LinkedHashMap<>();
        private final Map<Long, FileParseRequestSnapshot> byId = new LinkedHashMap<>();
        private final List<FileParseRequestSnapshot> saved = new ArrayList<>();

        List<FileParseRequestSnapshot> saved() {
            return List.copyOf(saved);
        }

        @Override
        public void save(FileParseRequestSnapshot request) {
            saved.add(request);
            byId.put(request.requestId(), request);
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
        public Optional<FileParseRequestSnapshot> findSnapshotById(Long tenantId, Long sourceAppId, Long requestId) {
            FileParseRequestSnapshot snapshot = byId.get(requestId);
            if (snapshot != null && snapshot.tenantId().equals(tenantId) && snapshot.sourceAppId().equals(sourceAppId)) {
                return Optional.of(snapshot);
            }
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
