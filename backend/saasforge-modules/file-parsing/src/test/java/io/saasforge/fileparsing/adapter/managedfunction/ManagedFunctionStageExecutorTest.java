package io.saasforge.fileparsing.adapter.managedfunction;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.file.application.CreateInternalFileUploadCommand;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FinalizeInternalArtifactCommand;
import io.saasforge.file.application.IssueInternalFileUploadUrlCommand;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileUploadUrl;
import io.saasforge.file.application.InternalFileUploadResult;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.fileparsing.adapter.file.FileParseRemoteArtifactFinalizer;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.stage.StageCompletion;
import io.saasforge.fileparsing.port.ManagedFunctionStageExecutionContext;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeCommand;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ManagedFunctionStageExecutorTest {

    private static final Long TENANT_ID = 7L;
    private static final Long SOURCE_APP_ID = 11L;
    private static final Long JOB_ID = 9001L;
    private static final Long REQUEST_ID = 301L;
    private static final Instant NOW = Instant.parse("2026-08-23T12:00:00Z");
    private static final String INPUT_DIGEST = "1".repeat(64);
    private static final String INPUT_CHECKSUM = "2".repeat(64);
    private static final String OUTPUT_CHECKSUM = "3".repeat(64);
    private static final String OUTPUT_DIGEST =
            "sha256:8f7fa43840282eb79620c982537413fd292a1beaef9d35808c2f6b4f9a4beafc";
    private static final String MULTI_PAGE_OUTPUT_DIGEST =
            "sha256:b24c5b37a952bc2772d041e30b99143d63a01e4c822d590d9f481c88820d8d87";
    private static final AppContext APP_CONTEXT = new AppContext(SOURCE_APP_ID, "platform", "Platform Console", 0L);
    private static final AppContextResolver APP_CONTEXT_RESOLVER = appId -> APP_CONTEXT;

    private final FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void invokesManagedFunctionSyncFinalizesArtifactsAndReturnsOnlySafePayload() {
        FileApplicationService fileService = mock(FileApplicationService.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        ManagedFunctionService managedFunctions = mock(ManagedFunctionService.class);
        when(fileService.createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                any(InternalFileExecutionContext.class)
        ))
                .thenReturn(new InternalFileProcessingUrl(
                        URI.create("https://files.example.test/internal/file-input-1?signature=read"),
                        "input.pdf",
                        "application/pdf",
                        NOW.plus(Duration.ofMinutes(5))
                ));
        when(internalArtifacts.createUpload(any(CreateInternalFileUploadCommand.class)))
                .thenReturn(new InternalFileUploadResult(
                        "file-output-1",
                        NOW.plus(Duration.ofMinutes(10)),
                        1_048_576L
                ));
        when(internalArtifacts.issueUploadUrl(any()))
                .thenReturn(new InternalFileUploadUrl(
                        "file-output-1",
                        URI.create("https://files.example.test/internal/file-output-1?signature=write"),
                        "PUT",
                        Map.of("x-upload-token", "redacted"),
                        NOW.plus(Duration.ofMinutes(5))
                ));
        when(internalArtifacts.finalizeUpload(any(FinalizeInternalArtifactCommand.class)))
                .thenReturn(new InternalFileDescriptor(
                        "file-output-1",
                        "internal-file-output-1.json",
                        "application/json",
                        128L,
                        OUTPUT_CHECKSUM
                ));
        when(managedFunctions.invoke(any(ManagedFunctionInvokeCommand.class)))
                .thenReturn(ManagedFunctionInvokeResult.completed(codec.encodeCompletion(StageCompletion.succeeded(
                        "fp-sync-9001-extract-1",
                        REQUEST_ID,
                        FileParseStageCode.EXTRACT,
                        1,
                        List.of(completedArtifact()),
                        OUTPUT_DIGEST,
                        Map.of("extractedFieldCount", 12),
                        Map.of("durationMs", 1200)
                )), "runtime-request-1"));
        ManagedFunctionStageExecutor executor = new ManagedFunctionStageExecutor(
                fileService,
                internalArtifacts,
                managedFunctions,
                codec,
                new FileParseRemoteArtifactFinalizer(internalArtifacts),
                clock,
                APP_CONTEXT_RESOLVER
        );

        FileParseProcessorResult result = executor.execute(executionContext());

        assertThat(result.outcome()).isEqualTo(FileParseStageOutcome.SUCCEEDED);
        assertThat(result.safePayload()).containsAllEntriesOf(Map.of(
                "extractedFieldCount", 12,
                "managedFunctionRuntimeRequestId", "runtime-request-1",
                "remoteArtifactCount", 1
        ));
        assertThat(result.safePayload()).containsKey("stageOutputArtifacts");
        assertNoAsyncWritebackMaterial(result.safePayload());

        ArgumentCaptor<ManagedFunctionInvokeCommand> commandCaptor =
                ArgumentCaptor.forClass(ManagedFunctionInvokeCommand.class);
        verify(managedFunctions).invoke(commandCaptor.capture());
        ManagedFunctionInvokeCommand command = commandCaptor.getValue();
        assertThat(command.functionCode()).isEqualTo(FileParseFunctionDefinitionProvider.DOCUMENT_EXTRACT_FUNCTION_CODE);
        assertThat(command.invocationMode()).isEqualTo(InvocationMode.SYNC);
        assertThat(command.invocationCode()).isEqualTo("fp-sync-9001-extract-1");
        assertThat(command.jobId()).isEqualTo(JOB_ID.toString());
        assertThat(command.tenantId()).isEqualTo(TENANT_ID.toString());
        assertThat(command.appId()).isEqualTo(SOURCE_APP_ID.toString());
        assertThat(codec.isValidInvocationFor(command.input(), FileParseStageCode.EXTRACT)).isTrue();
        assertThat(objectMap(command.input().get("safeParameters")))
                .containsEntry("functionCode", FileParseFunctionDefinitionProvider.DOCUMENT_EXTRACT_FUNCTION_CODE)
                .containsEntry("maximumPages", 8)
                .containsEntry("maximumArtifacts", 9)
                .containsEntry("maximumBytes", 2_097_152L)
                .containsEntry("timeoutSeconds", 120)
                .containsEntry("maxImageWidth", 640)
                .doesNotContainKey("invocationMode");
        assertThat(objectMap(command.input().get("resourceProfile")))
                .containsEntry("maximumPages", 8)
                .containsEntry("maximumArtifacts", 9)
                .containsEntry("maximumBytes", 2_097_152L)
                .containsEntry("timeoutSeconds", 120L);
        assertThat(objectMap(command.input().get("writeback"))).isEmpty();
        assertThat(command.input()).containsEntry("deadlineAt", NOW.plusSeconds(120).toString());
        assertThat(command.input().toString().toLowerCase())
                .doesNotContain("callback")
                .doesNotContain("bearer");

        verify(fileService).createInternalProcessingUrl(
                new CreateInternalFileProcessingUrlCommand(
                        TENANT_ID,
                        "file-input-1",
                        "file-parse-stage-extract",
                        Set.of("application/pdf"),
                        new ExpectedFileBinding("FILE_PARSE_REQUEST", REQUEST_ID.toString(), "INPUT")
                ),
                new InternalFileExecutionContext(
                        APP_CONTEXT,
                        "FILE_PARSE_REQUEST:301:file-parse-stage-extract"
                )
        );
        verify(internalArtifacts).createUpload(new CreateInternalFileUploadCommand(
                TENANT_ID,
                SOURCE_APP_ID,
                new ExpectedFileBinding("FILE_PARSE_REQUEST", REQUEST_ID.toString(), "EXTRACTED_JSON"),
                1_048_576L,
                Duration.ofMinutes(10),
                "file-parse-stage-upload:7:11:301:extract:1:extracted-json:extracted-json",
                "async-job:9001:attempt:1"
        ));
        verify(internalArtifacts).issueUploadUrl(
                new io.saasforge.file.application.IssueInternalFileUploadUrlCommand(
                        TENANT_ID,
                        SOURCE_APP_ID,
                        "file-output-1",
                        "application/json",
                        Duration.ofMinutes(5), null, "async-job:9001:attempt:1"
                )
        );
        verify(internalArtifacts).finalizeUpload(new FinalizeInternalArtifactCommand(
                TENANT_ID,
                SOURCE_APP_ID,
                "file-output-1",
                "application/json",
                128L,
                OUTPUT_CHECKSUM, "async-job:9001:attempt:1"
        ));
    }

    @Test
    void sanitizesManagedFunctionSyncInvocationFailureBeforeReturningPayload() {
        FileApplicationService fileService = mock(FileApplicationService.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        ManagedFunctionService managedFunctions = mock(ManagedFunctionService.class);
        stubRemoteAccess(fileService, internalArtifacts);
        when(managedFunctions.invoke(any(ManagedFunctionInvokeCommand.class)))
                .thenReturn(ManagedFunctionInvokeResult.failed(
                        new ManagedFunctionInvokeResult.ManagedFunctionError(
                                "TOKEN_LEAK_/var/private",
                                "failed with token=secret-value at /var/private/input.pdf",
                                false
                        ),
                        "runtime-request-1"
                ));
        ManagedFunctionStageExecutor executor = new ManagedFunctionStageExecutor(
                fileService,
                internalArtifacts,
                managedFunctions,
                codec,
                new FileParseRemoteArtifactFinalizer(internalArtifacts),
                clock,
                APP_CONTEXT_RESOLVER
        );

        FileParseProcessorResult result = executor.execute(executionContext());

        assertThat(result.outcome()).isEqualTo(FileParseStageOutcome.FAILED);
        assertThat(result.safePayload())
                .containsEntry("errorCode", "REMOTE_FAILED")
                .containsEntry("errorMessage", "managed function stage failed")
                .containsEntry("retryable", false)
                .containsEntry("managedFunctionRuntimeRequestId", "runtime-request-1");
        assertNoRemoteFailureMaterial(result.safePayload());
        verify(internalArtifacts, never()).finalizeUpload(any(FinalizeInternalArtifactCommand.class));
    }

    @Test
    void sanitizesFailedSyncCompletionBeforeReturningPayload() {
        FileApplicationService fileService = mock(FileApplicationService.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        ManagedFunctionService managedFunctions = mock(ManagedFunctionService.class);
        stubRemoteAccess(fileService, internalArtifacts);
        when(managedFunctions.invoke(any(ManagedFunctionInvokeCommand.class)))
                .thenReturn(ManagedFunctionInvokeResult.completed(codec.encodeCompletion(StageCompletion.failed(
                        "fp-sync-9001-extract-1",
                        REQUEST_ID,
                        FileParseStageCode.EXTRACT,
                        1,
                        new io.saasforge.fileparsing.core.stage.FileParseSafeError(
                                "SECRET_TOKEN_CODE",
                                "remote failed with token=secret-value at /var/private/input.pdf",
                                true
                        ),
                        Map.of("providerErrorCode", "SECRET_TOKEN_CODE")
                )), "runtime-request-1"));
        ManagedFunctionStageExecutor executor = new ManagedFunctionStageExecutor(
                fileService,
                internalArtifacts,
                managedFunctions,
                codec,
                new FileParseRemoteArtifactFinalizer(internalArtifacts),
                clock,
                APP_CONTEXT_RESOLVER
        );

        FileParseProcessorResult result = executor.execute(executionContext());

        assertThat(result.outcome()).isEqualTo(FileParseStageOutcome.FAILED);
        assertThat(result.safePayload())
                .containsEntry("errorCode", "REMOTE_FAILED")
                .containsEntry("errorMessage", "managed function stage failed")
                .containsEntry("retryable", true)
                .containsEntry("managedFunctionRuntimeRequestId", "runtime-request-1");
        assertNoRemoteFailureMaterial(result.safePayload());
        verify(internalArtifacts, never()).finalizeUpload(any(FinalizeInternalArtifactCommand.class));
    }

    @Test
    void rejectsSyncCompletionWithSubstitutedUploadBeforeFinalizingArtifacts() {
        FileApplicationService fileService = mock(FileApplicationService.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        ManagedFunctionService managedFunctions = mock(ManagedFunctionService.class);
        when(fileService.createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                any(InternalFileExecutionContext.class)
        ))
                .thenReturn(new InternalFileProcessingUrl(
                        URI.create("https://files.example.test/internal/file-input-1?signature=read"),
                        "input.pdf",
                        "application/pdf",
                        NOW.plus(Duration.ofMinutes(5))
                ));
        when(internalArtifacts.createUpload(any(CreateInternalFileUploadCommand.class)))
                .thenReturn(new InternalFileUploadResult(
                        "file-output-1",
                        NOW.plus(Duration.ofMinutes(10)),
                        1_048_576L
                ));
        when(internalArtifacts.issueUploadUrl(any()))
                .thenReturn(new InternalFileUploadUrl(
                        "file-output-1",
                        URI.create("https://files.example.test/internal/file-output-1?signature=write"),
                        "PUT",
                        Map.of(),
                        NOW.plus(Duration.ofMinutes(5))
                ));
        when(managedFunctions.invoke(any(ManagedFunctionInvokeCommand.class)))
                .thenReturn(ManagedFunctionInvokeResult.completed(codec.encodeCompletion(StageCompletion.succeeded(
                        "fp-sync-9001-extract-1",
                        REQUEST_ID,
                        FileParseStageCode.EXTRACT,
                        1,
                        List.of(new CompletedArtifactRef(
                                "file-output-substituted",
                                "EXTRACTED_JSON",
                                "application/json",
                                128L,
                                OUTPUT_CHECKSUM
                        )),
                        OUTPUT_DIGEST,
                        Map.of("extractedFieldCount", 12),
                        Map.of()
                )), "runtime-request-1"));
        ManagedFunctionStageExecutor executor = new ManagedFunctionStageExecutor(
                fileService,
                internalArtifacts,
                managedFunctions,
                codec,
                new FileParseRemoteArtifactFinalizer(internalArtifacts),
                clock,
                APP_CONTEXT_RESOLVER
        );

        assertThatThrownBy(() -> executor.execute(executionContext()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("prepared output upload");

        verify(internalArtifacts).createUpload(any(CreateInternalFileUploadCommand.class));
        verify(internalArtifacts).issueUploadUrl(any());
        verify(internalArtifacts, never()).finalizeUpload(any(FinalizeInternalArtifactCommand.class));
    }

    @Test
    void syncPreprocessUsesConfiguredRemoteOutputRolesAndAllowsOptionalRepeatedPageOutputs() {
        FileApplicationService fileService = mock(FileApplicationService.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        ManagedFunctionService managedFunctions = mock(ManagedFunctionService.class);
        when(fileService.createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                any(InternalFileExecutionContext.class)
        ))
                .thenReturn(new InternalFileProcessingUrl(
                        URI.create("https://files.example.test/internal/file-input-1?signature=read"),
                        "input.pdf",
                        "application/pdf",
                        NOW.plus(Duration.ofMinutes(5))
                ));
        AtomicInteger uploadSequence = new AtomicInteger();
        when(internalArtifacts.createUpload(any(CreateInternalFileUploadCommand.class)))
                .thenAnswer(invocation -> {
                    CreateInternalFileUploadCommand command = invocation.getArgument(0);
                    int sequence = uploadSequence.incrementAndGet();
                    return new InternalFileUploadResult(
                            "file-page-" + sequence,
                            NOW.plus(Duration.ofMinutes(10)),
                            command.maximumBytes()
                    );
                });
        when(internalArtifacts.issueUploadUrl(any(IssueInternalFileUploadUrlCommand.class)))
                .thenAnswer(invocation -> {
                    IssueInternalFileUploadUrlCommand command = invocation.getArgument(0);
                    String sequence = command.fileCode().substring("file-page-".length());
                    return new InternalFileUploadUrl(
                            "file-page-" + sequence,
                            URI.create("https://files.example.test/internal/file-page-" + sequence + "?signature=write"),
                            "PUT",
                            Map.of("x-upload-token", "redacted"),
                            NOW.plus(Duration.ofMinutes(5))
                    );
                });
        when(internalArtifacts.finalizeUpload(any(FinalizeInternalArtifactCommand.class)))
                .thenAnswer(invocation -> {
                    FinalizeInternalArtifactCommand command = invocation.getArgument(0);
                    String sequence = command.fileCode().substring("file-page-".length());
                    return new InternalFileDescriptor(
                            "file-page-" + sequence,
                            "page-" + sequence + ".png",
                            command.contentType(),
                            command.sizeBytes(),
                            command.checksumSha256()
                    );
                });
        when(managedFunctions.invoke(any(ManagedFunctionInvokeCommand.class)))
                .thenAnswer(invocation -> {
                    ManagedFunctionInvokeCommand command = invocation.getArgument(0);
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> outputUploads =
                            (List<Map<String, Object>>) command.input().get("outputUploads");
                    assertThat(outputUploads).hasSize(3);
                    assertThat(outputUploads)
                            .allSatisfy(upload -> assertThat(upload)
                                    .containsEntry("artifactRole", "PREPROCESS_PAGE")
                                    .containsEntry("required", false))
                            .extracting(upload -> upload.get("slotCode"))
                            .containsExactly("preprocess-page-1", "preprocess-page-2", "preprocess-page-3");
                    return ManagedFunctionInvokeResult.completed(codec.encodeCompletion(StageCompletion.succeeded(
                            "fp-sync-9001-preprocess-1",
                            REQUEST_ID,
                            FileParseStageCode.PREPROCESS,
                            1,
                            List.of(
                                    new CompletedArtifactRef(
                                            "file-page-1",
                                            "PREPROCESS_PAGE",
                                            "image/png",
                                            128L,
                                            OUTPUT_CHECKSUM
                                    ),
                                    new CompletedArtifactRef(
                                            "file-page-2",
                                            "PREPROCESS_PAGE",
                                            "image/png",
                                            256L,
                                            "4".repeat(64)
                                    )
                            ),
                            MULTI_PAGE_OUTPUT_DIGEST,
                            Map.of("preprocessedPageCount", 2),
                            Map.of("durationMs", 1200)
                    )), "runtime-request-1");
                });
        ManagedFunctionStageExecutor executor = new ManagedFunctionStageExecutor(
                fileService,
                internalArtifacts,
                managedFunctions,
                codec,
                new FileParseRemoteArtifactFinalizer(internalArtifacts),
                clock,
                APP_CONTEXT_RESOLVER
        );

        FileParseProcessorResult result = executor.execute(preprocessExecutionContext());

        assertThat(result.outcome()).isEqualTo(FileParseStageOutcome.SUCCEEDED);
        assertThat(result.safePayload()).containsEntry("preprocessedPageCount", 2);
        ArgumentCaptor<CreateInternalFileUploadCommand> uploadCaptor =
                ArgumentCaptor.forClass(CreateInternalFileUploadCommand.class);
        verify(internalArtifacts, times(3)).createUpload(uploadCaptor.capture());
        assertThat(uploadCaptor.getAllValues())
                .extracting(command -> command.targetBinding().bizRole())
                .containsExactly("PREPROCESS_PAGE", "PREPROCESS_PAGE", "PREPROCESS_PAGE");
    }

    private static void stubRemoteAccess(
            FileApplicationService fileService,
            InternalArtifactApplicationService internalArtifacts
    ) {
        when(fileService.createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                any(InternalFileExecutionContext.class)
        ))
                .thenReturn(new InternalFileProcessingUrl(
                        URI.create("https://files.example.test/internal/file-input-1?signature=read"),
                        "input.pdf",
                        "application/pdf",
                        NOW.plus(Duration.ofMinutes(5))
                ));
        when(internalArtifacts.createUpload(any(CreateInternalFileUploadCommand.class)))
                .thenReturn(new InternalFileUploadResult(
                        "file-output-1",
                        NOW.plus(Duration.ofMinutes(10)),
                        1_048_576L
                ));
        when(internalArtifacts.issueUploadUrl(any()))
                .thenReturn(new InternalFileUploadUrl(
                        "file-output-1",
                        URI.create("https://files.example.test/internal/file-output-1?signature=write"),
                        "PUT",
                        Map.of("x-upload-token", "redacted"),
                        NOW.plus(Duration.ofMinutes(5))
                ));
    }

    private static ManagedFunctionStageExecutionContext executionContext() {
        return new ManagedFunctionStageExecutionContext(
                processorContext(),
                JOB_ID,
                1,
                3,
                1,
                "document.extract",
                "v1",
                INPUT_DIGEST,
                Map.of(
                        "functionCode", FileParseFunctionDefinitionProvider.DOCUMENT_EXTRACT_FUNCTION_CODE,
                        "invocationMode", "SYNC",
                        "timeoutSeconds", 120,
                        "maximumPages", 8,
                        "maximumArtifacts", 9,
                        "maximumBytes", 2_097_152L,
                        "maxImageWidth", 640
                )
        );
    }

    private static FileParseProcessorContext processorContext() {
        return new FileParseProcessorContext(
                TENANT_ID,
                SOURCE_APP_ID,
                REQUEST_ID,
                FileParseStageCode.EXTRACT,
                Map.of(
                        "inputFileCode", "file-input-1",
                        "inputArtifactRole", "INPUT",
                        "inputFilename", "input.pdf",
                        "inputContentType", "application/pdf",
                        "inputSizeBytes", 4096L,
                        "inputChecksumSha256", INPUT_CHECKSUM
                )
        );
    }

    private static ManagedFunctionStageExecutionContext preprocessExecutionContext() {
        return new ManagedFunctionStageExecutionContext(
                new FileParseProcessorContext(
                        TENANT_ID,
                        SOURCE_APP_ID,
                        REQUEST_ID,
                        FileParseStageCode.PREPROCESS,
                        Map.of(
                                "inputFileCode", "file-input-1",
                                "inputArtifactRole", "INPUT",
                                "inputFilename", "input.pdf",
                                "inputContentType", "application/pdf",
                                "inputSizeBytes", 4096L,
                                "inputChecksumSha256", INPUT_CHECKSUM
                        )
                ),
                JOB_ID,
                1,
                2,
                1,
                "builtin.document-preprocess",
                "v1",
                INPUT_DIGEST,
                Map.of(
                        "functionCode", FileParseFunctionDefinitionProvider.DOCUMENT_PREPROCESS_FUNCTION_CODE,
                        "invocationMode", "SYNC",
                        "maximumPages", 3,
                        "maximumArtifacts", 4,
                        "maximumBytes", 2_097_152L,
                        "remoteOutputArtifactRoles", List.of("PREPROCESS_PAGE")
                ),
                Set.of(
                        io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.ARCHIVE_MEMBER,
                        io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.PREPROCESS_PAGE,
                        io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.NATIVE_TEXT
                )
        );
    }

    private static CompletedArtifactRef completedArtifact() {
        return new CompletedArtifactRef(
                "file-output-1",
                "EXTRACTED_JSON",
                "application/json",
                128L,
                OUTPUT_CHECKSUM
        );
    }

    private static void assertNoAsyncWritebackMaterial(Map<String, Object> payload) {
        String serialized = payload.toString().toLowerCase();
        assertThat(serialized).doesNotContain("writeback");
        assertThat(serialized).doesNotContain("callback");
        assertThat(serialized).doesNotContain("token");
        assertThat(serialized).doesNotContain("authorization");
    }

    private static void assertNoRemoteFailureMaterial(Map<String, Object> payload) {
        String serialized = payload.toString().toLowerCase();
        assertThat(serialized).doesNotContain("secret");
        assertThat(serialized).doesNotContain("token");
        assertThat(serialized).doesNotContain("/var/private");
        assertThat(serialized).doesNotContain("input.pdf");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> objectMap(Object value) {
        assertThat(value).isInstanceOf(Map.class);
        return (Map<String, Object>) value;
    }

}
