package io.saasforge.fileparsing.application.pipeline;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.port.AsyncJobWritebackUseCase;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileUploadUrl;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.InternalFileProcessingUrl;
import io.saasforge.file.application.IssueInternalFileUploadUrlCommand;
import io.saasforge.fileparsing.adapter.managedfunction.FileParseStageEnvelopeCodec;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageOutcome;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.FileParseOutputUpload;
import io.saasforge.fileparsing.core.stage.StageCompletion;
import io.saasforge.fileparsing.core.stage.StageInvocation;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseStageDispatcherTest {

    private static final Long TENANT_ID = 7L;
    private static final Long SOURCE_APP_ID = 11L;
    private static final Long JOB_ID = 9001L;
    private static final Long REQUEST_ID = 301L;
    private static final Instant NOW = Instant.parse("2026-08-23T12:00:00Z");
    private static final String INPUT_DIGEST = "1".repeat(64);
    private static final String INPUT_CHECKSUM = "2".repeat(64);
    private static final AppContext APP_CONTEXT = new AppContext(SOURCE_APP_ID, "platform", "Platform Console", 0L);
    private static final AppContextResolver APP_CONTEXT_RESOLVER = appId -> APP_CONTEXT;

    @Test
    void dispatchesCommittedReceiptWithShortLivedAuthorizationsOnlyInInvocationEnvelope() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(remoteReceipt());
        FileApplicationService files = mock(FileApplicationService.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        ManagedFunctionService managedFunctions = mock(ManagedFunctionService.class);
        AsyncJobWritebackUseCase writeback = mock(AsyncJobWritebackUseCase.class);
        when(files.createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                any(InternalFileExecutionContext.class)
        ))
                .thenReturn(new InternalFileProcessingUrl(
                        URI.create("https://files.example.test/input"),
                        "input.pdf",
                        "application/pdf",
                        NOW.plus(Duration.ofMinutes(2)), 123L
                ));
        when(internalArtifacts.issueUploadUrl(any(IssueInternalFileUploadUrlCommand.class)))
                .thenReturn(new InternalFileUploadUrl(
                        "file-output-1",
                        URI.create("https://files.example.test/output"),
                        "PUT",
                        Map.of("x-upload-token", "hidden"),
                        NOW.plus(Duration.ofMinutes(2)), 123L
                ));
        when(managedFunctions.invokeOwnedAsync(any(ManagedFunctionInvokeCommand.class), any()))
                .thenReturn(ManagedFunctionInvokeResult.accepted("provider-request-1"));
        FileParseStageDispatcher dispatcher = new FileParseStageDispatcher(
                receipts,
                files,
                internalArtifacts,
                managedFunctions,
                writeback,
                new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper()),
                Clock.fixed(NOW, ZoneOffset.UTC),
                APP_CONTEXT_RESOLVER,
                mock(FileParseRemoteDispatchPublication.class)
        );

        var dispatched = dispatch(dispatcher, receipts);

        assertThat(dispatched.dispatched()).isTrue();
        assertThat(dispatched.receiptStatus()).isEqualTo(FileParseStageReceiptStatus.WAITING_CALLBACK);
        assertNoAuthorizationMaterial(receipts.current.inputArtifactRefs());
        assertNoAuthorizationMaterial(receipts.current.outputArtifactRefs());

        ArgumentCaptor<ManagedFunctionInvokeCommand> commandCaptor =
                ArgumentCaptor.forClass(ManagedFunctionInvokeCommand.class);
        verify(managedFunctions).invokeOwnedAsync(commandCaptor.capture(), any());
        ManagedFunctionInvokeCommand command = commandCaptor.getValue();
        assertThat(command.invocationMode()).isEqualTo(InvocationMode.ASYNC);
        assertThat(command.invocationCode()).isEqualTo("fp-5001");
        assertThat(command.tenantId()).isEqualTo(TENANT_ID.toString());
        assertThat(command.appId()).isEqualTo(SOURCE_APP_ID.toString());
        assertThat(command.jobId()).isEqualTo(JOB_ID.toString());
        assertThat(command.input()).containsEntry("invocationCode", "fp-5001");
        assertThat(command.input()).containsEntry("stageCode", "EXTRACT");
        assertThat(command.input()).containsEntry("tenantId", TENANT_ID.toString());
        assertThat(command.input()).containsEntry("sourceAppId", SOURCE_APP_ID.toString());
        assertThat(command.input().toString()).contains("https://files.example.test/input");
        assertThat(command.input().toString()).contains("https://files.example.test/output");
        assertThat(command.input().toString()).contains("x-upload-token");
        verifyNoInteractions(writeback);
    }

    @Test
    void acceptanceUnknownKeepsReceiptWaitingForSameInvocationWithoutWriteback() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(remoteReceipt());
        FileApplicationService files = mock(FileApplicationService.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        ManagedFunctionService managedFunctions = mock(ManagedFunctionService.class);
        AsyncJobWritebackUseCase writeback = mock(AsyncJobWritebackUseCase.class);
        when(files.createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                any(InternalFileExecutionContext.class)
        ))
                .thenReturn(new InternalFileProcessingUrl(
                        URI.create("https://files.example.test/input"),
                        "input.pdf",
                        "application/pdf",
                        NOW.plus(Duration.ofMinutes(2)), 123L
                ));
        when(internalArtifacts.issueUploadUrl(any(IssueInternalFileUploadUrlCommand.class)))
                .thenReturn(new InternalFileUploadUrl(
                        "file-output-1",
                        URI.create("https://files.example.test/output"),
                        "PUT",
                        Map.of(),
                        NOW.plus(Duration.ofMinutes(2)), 123L
                ));
        when(managedFunctions.invokeOwnedAsync(any(ManagedFunctionInvokeCommand.class), any()))
                .thenReturn(ManagedFunctionInvokeResult.failed(
                        new ManagedFunctionInvokeResult.ManagedFunctionError(
                                "ACCEPTANCE_UNKNOWN",
                                "provider acceptance is unknown",
                                true
                        ),
                        null
                ));
        FileParseStageDispatcher dispatcher = new FileParseStageDispatcher(
                receipts,
                files,
                internalArtifacts,
                managedFunctions,
                writeback,
                new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper()),
                Clock.fixed(NOW, ZoneOffset.UTC),
                APP_CONTEXT_RESOLVER,
                mock(FileParseRemoteDispatchPublication.class)
        );

        var dispatched = dispatch(dispatcher, receipts);

        assertThat(dispatched.dispatched()).isTrue();
        assertThat(dispatched.receiptStatus()).isEqualTo(FileParseStageReceiptStatus.WAITING_CALLBACK);
        assertThat(dispatched.safeMetrics()).containsEntry("acceptanceUnknown", true);
        verifyNoInteractions(writeback);
    }

    @Test
    void dispatchSanitizesRejectedManagedFunctionErrorBeforeReceiptAndWriteback() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(remoteReceipt());
        FileApplicationService files = mock(FileApplicationService.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        ManagedFunctionService managedFunctions = mock(ManagedFunctionService.class);
        AsyncJobWritebackUseCase writeback = mock(AsyncJobWritebackUseCase.class);
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        when(files.createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                any(InternalFileExecutionContext.class)
        ))
                .thenReturn(new InternalFileProcessingUrl(
                        URI.create("https://files.example.test/input"),
                        "input.pdf",
                        "application/pdf",
                        NOW.plus(Duration.ofMinutes(2)), 123L
                ));
        when(internalArtifacts.issueUploadUrl(any(IssueInternalFileUploadUrlCommand.class)))
                .thenReturn(new InternalFileUploadUrl(
                        "file-output-1",
                        URI.create("https://files.example.test/output"),
                        "PUT",
                        Map.of(),
                        NOW.plus(Duration.ofMinutes(2)), 123L
                ));
        when(managedFunctions.invokeOwnedAsync(any(ManagedFunctionInvokeCommand.class), any()))
                .thenReturn(ManagedFunctionInvokeResult.failed(
                        new ManagedFunctionInvokeResult.ManagedFunctionError(
                                "TOKEN_LEAK_/var/private",
                                "failed with token=secret-value at /var/private/input.pdf",
                                false
                        ),
                        null
                ));
        FileParseStageDispatcher dispatcher = new FileParseStageDispatcher(
                receipts,
                files,
                internalArtifacts,
                managedFunctions,
                writeback,
                codec,
                Clock.fixed(NOW, ZoneOffset.UTC),
                APP_CONTEXT_RESOLVER,
                mock(FileParseRemoteDispatchPublication.class)
        );

        var dispatched = dispatch(dispatcher, receipts);

        assertThat(dispatched.dispatched()).isTrue();
        assertThat(dispatched.receiptStatus()).isEqualTo(FileParseStageReceiptStatus.FAILED);
        assertThat(dispatched.safeMetrics())
                .containsEntry("errorCode", "REMOTE_REJECTED")
                .containsEntry("retryable", false);
        assertNoRemoteFailureMaterial(dispatched.safeMetrics());

        ArgumentCaptor<AsyncJobWritebackCommand> writebackCaptor =
                ArgumentCaptor.forClass(AsyncJobWritebackCommand.class);
        verify(writeback).writeResult(writebackCaptor.capture());
        StageCompletion completion = codec.decodeCompletion(writebackCaptor.getValue().rawResultPayload());
        assertThat(completion.status()).isEqualTo(FileParseStageOutcome.FAILED);
        assertThat(completion.safeError().code()).isEqualTo("REMOTE_REJECTED");
        assertThat(completion.safeError().message()).isEqualTo("managed function invocation was rejected");
        assertThat(completion.safeError().retryable()).isFalse();
        assertNoRemoteFailureMaterial(writebackCaptor.getValue().rawResultPayload());
    }

    @Test
    void dispatchClampsInvocationDeadlineToShortLivedAuthorizationWindow() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(
                remoteReceipt(NOW.plus(Duration.ofMinutes(30)))
        );
        FileApplicationService files = mock(FileApplicationService.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        ManagedFunctionService managedFunctions = mock(ManagedFunctionService.class);
        AsyncJobWritebackUseCase writeback = mock(AsyncJobWritebackUseCase.class);
        when(files.createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                any(InternalFileExecutionContext.class)
        ))
                .thenReturn(new InternalFileProcessingUrl(
                        URI.create("https://files.example.test/input"),
                        "input.pdf",
                        "application/pdf",
                        NOW.plus(Duration.ofMinutes(2)), 123L
                ));
        when(internalArtifacts.issueUploadUrl(any(IssueInternalFileUploadUrlCommand.class)))
                .thenReturn(new InternalFileUploadUrl(
                        "file-output-1",
                        URI.create("https://files.example.test/output"),
                        "PUT",
                        Map.of(),
                        NOW.plus(Duration.ofMinutes(2)), 123L
                ));
        when(managedFunctions.invokeOwnedAsync(any(ManagedFunctionInvokeCommand.class), any()))
                .thenReturn(ManagedFunctionInvokeResult.accepted("provider-request-1"));
        FileParseStageDispatcher dispatcher = new FileParseStageDispatcher(
                receipts,
                files,
                internalArtifacts,
                managedFunctions,
                writeback,
                new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper()),
                Clock.fixed(NOW, ZoneOffset.UTC),
                APP_CONTEXT_RESOLVER,
                mock(FileParseRemoteDispatchPublication.class)
        );

        var dispatched = dispatch(dispatcher, receipts);

        assertThat(dispatched.dispatched()).isTrue();
        ArgumentCaptor<ManagedFunctionInvokeCommand> commandCaptor =
                ArgumentCaptor.forClass(ManagedFunctionInvokeCommand.class);
        verify(managedFunctions).invokeOwnedAsync(commandCaptor.capture(), any());
        assertThat(commandCaptor.getValue().input()).containsEntry(
                "deadlineAt",
                NOW.plus(Duration.ofMinutes(5)).toString()
        );
        assertThat(objectMap(commandCaptor.getValue().input().get("resourceProfile")))
                .containsEntry("timeoutSeconds", 300L);
        verifyNoInteractions(writeback);
    }

    @Test
    void dispatchUsesReceiptSafeParametersForResourceProfile() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(
                remoteReceipt(
                        NOW.plus(Duration.ofMinutes(5)),
                        Map.of(
                                "safeParameters", Map.of(
                                        "maximumPages", 8,
                                        "maximumArtifacts", 9,
                                        "maximumBytes", 2_097_152L,
                                        "timeoutSeconds", 120
                                )
                        )
                )
        );
        FileApplicationService files = mock(FileApplicationService.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        ManagedFunctionService managedFunctions = mock(ManagedFunctionService.class);
        AsyncJobWritebackUseCase writeback = mock(AsyncJobWritebackUseCase.class);
        when(files.createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                any(InternalFileExecutionContext.class)
        ))
                .thenReturn(new InternalFileProcessingUrl(
                        URI.create("https://files.example.test/input"),
                        "input.pdf",
                        "application/pdf",
                        NOW.plus(Duration.ofMinutes(2)), 123L
                ));
        when(internalArtifacts.issueUploadUrl(any(IssueInternalFileUploadUrlCommand.class)))
                .thenReturn(new InternalFileUploadUrl(
                        "file-output-1",
                        URI.create("https://files.example.test/output"),
                        "PUT",
                        Map.of(),
                        NOW.plus(Duration.ofMinutes(2)), 123L
                ));
        when(managedFunctions.invokeOwnedAsync(any(ManagedFunctionInvokeCommand.class), any()))
                .thenReturn(ManagedFunctionInvokeResult.accepted("provider-request-1"));
        FileParseStageDispatcher dispatcher = new FileParseStageDispatcher(
                receipts,
                files,
                internalArtifacts,
                managedFunctions,
                writeback,
                new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper()),
                Clock.fixed(NOW, ZoneOffset.UTC),
                APP_CONTEXT_RESOLVER,
                mock(FileParseRemoteDispatchPublication.class)
        );

        var dispatched = dispatch(dispatcher, receipts);

        assertThat(dispatched.dispatched()).isTrue();
        ArgumentCaptor<ManagedFunctionInvokeCommand> commandCaptor =
                ArgumentCaptor.forClass(ManagedFunctionInvokeCommand.class);
        verify(managedFunctions).invokeOwnedAsync(commandCaptor.capture(), any());
        assertThat(objectMap(commandCaptor.getValue().input().get("safeParameters")))
                .containsEntry("maximumPages", 8)
                .containsEntry("maximumArtifacts", 9)
                .containsEntry("maximumBytes", 2_097_152L)
                .containsEntry("timeoutSeconds", 120);
        assertThat(objectMap(commandCaptor.getValue().input().get("resourceProfile")))
                .containsEntry("maximumPages", 8)
                .containsEntry("maximumArtifacts", 9)
                .containsEntry("maximumBytes", 2_097_152L)
                .containsEntry("timeoutSeconds", 120L);
        assertThat(commandCaptor.getValue().input()).containsEntry(
                "deadlineAt",
                NOW.plusSeconds(120).toString()
        );
    }

    @Test
    void dispatchPreservesOptionalOutputUploadSlotsFromPreparedReceipt() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(new FileParseStageReceiptSnapshot(
                5001L,
                TENANT_ID,
                SOURCE_APP_ID,
                REQUEST_ID,
                JOB_ID,
                FileParseStageCode.PREPROCESS,
                1,
                "builtin.document-preprocess",
                "v2",
                1,
                1,
                "3".repeat(64),
                FileParseExecutionTarget.MANAGED_FUNCTION,
                "fp-5001",
                FileParseStageReceiptStatus.DISPATCH_PENDING,
                INPUT_DIGEST,
                null,
                Map.of("INPUT", inputRef()),
                Map.of(
                        "file-page-1", outputUploadRef("file-page-1",
                "PREPROCESS_PAGE",
                List.of("image/png"),
                false,
                "preprocess-page-1"),
                        "file-page-2", outputUploadRef("file-page-2",
                "PREPROCESS_PAGE",
                List.of("image/png"),
                false,
                "preprocess-page-2")
                ),
                Map.of(
                        "safeParameters", Map.of(
                                "maximumPages", 2,
                                "maximumArtifacts", 2,
                                "maximumBytes", 2_097_152L,
                                "timeoutSeconds", 120
                        )
                ),
                null,
                false,
                NOW.plus(Duration.ofMinutes(5)),
                NOW.minusSeconds(10),
                null,
                null,
                0
        , 0L, null, null, null, Map.of(), null));
        FileApplicationService files = mock(FileApplicationService.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        ManagedFunctionService managedFunctions = mock(ManagedFunctionService.class);
        AsyncJobWritebackUseCase writeback = mock(AsyncJobWritebackUseCase.class);
        FileParseStageEnvelopeCodec codec = new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper());
        when(files.createInternalProcessingUrl(
                any(CreateInternalFileProcessingUrlCommand.class),
                any(InternalFileExecutionContext.class)
        ))
                .thenReturn(new InternalFileProcessingUrl(
                        URI.create("https://files.example.test/input"),
                        "input.pdf",
                        "application/pdf",
                        NOW.plus(Duration.ofMinutes(2)), 123L
                ));
        when(internalArtifacts.issueUploadUrl(any(IssueInternalFileUploadUrlCommand.class)))
                .thenAnswer(invocation -> {
                    IssueInternalFileUploadUrlCommand command = invocation.getArgument(0);
                    String sequence = command.fileCode().substring("file-page-".length());
                    return new InternalFileUploadUrl(
                            "file-page-" + sequence,
                            URI.create("https://files.example.test/output-" + sequence),
                            "PUT",
                            Map.of(),
                            NOW.plus(Duration.ofMinutes(2)), 123L
                    );
                });
        when(managedFunctions.invokeOwnedAsync(any(ManagedFunctionInvokeCommand.class), any()))
                .thenReturn(ManagedFunctionInvokeResult.accepted("provider-request-1"));
        FileParseStageDispatcher dispatcher = new FileParseStageDispatcher(
                receipts,
                files,
                internalArtifacts,
                managedFunctions,
                writeback,
                codec,
                Clock.fixed(NOW, ZoneOffset.UTC),
                APP_CONTEXT_RESOLVER,
                mock(FileParseRemoteDispatchPublication.class)
        );

        var dispatched = dispatch(dispatcher, receipts);

        assertThat(dispatched.dispatched()).isTrue();
        ArgumentCaptor<ManagedFunctionInvokeCommand> commandCaptor =
                ArgumentCaptor.forClass(ManagedFunctionInvokeCommand.class);
        verify(managedFunctions).invokeOwnedAsync(commandCaptor.capture(), any());
        StageInvocation invocation = codec.decodeInvocation(commandCaptor.getValue().input());
        assertThat(invocation.outputUploads())
                .extracting(FileParseOutputUpload::required)
                .containsExactly(false, false);
        assertThat(invocation.outputUploads())
                .extracting(FileParseOutputUpload::slotCode)
                .containsExactly("preprocess-page-1", "preprocess-page-2");
        assertThat(invocation.outputUploads())
                .extracting(FileParseOutputUpload::artifactRole)
                .containsExactly("PREPROCESS_PAGE", "PREPROCESS_PAGE");
    }

    @Test
    void dispatchReceiptRetriesWhenPendingReceiptCannotBeClaimed() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository(remoteReceipt(), false);
        FileApplicationService files = mock(FileApplicationService.class);
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        ManagedFunctionService managedFunctions = mock(ManagedFunctionService.class);
        AsyncJobWritebackUseCase writeback = mock(AsyncJobWritebackUseCase.class);
        FileParseStageDispatcher dispatcher = new FileParseStageDispatcher(
                receipts,
                files,
                internalArtifacts,
                managedFunctions,
                writeback,
                new FileParseStageEnvelopeCodec(new tools.jackson.databind.json.JsonMapper()),
                Clock.fixed(NOW, ZoneOffset.UTC),
                APP_CONTEXT_RESOLVER,
                mock(FileParseRemoteDispatchPublication.class)
        );

        assertThatThrownBy(() -> dispatcher.dispatchReceipt(dispatchJob(remoteReceipt()), FileParseRemoteStageDispatchJobPayload.of(remoteReceipt())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not claimable");

        verifyNoInteractions(files, internalArtifacts, managedFunctions, writeback);
    }

    private static FileParseStageDispatchResult dispatch(FileParseStageDispatcher dispatcher, InMemoryReceiptRepository receipts) {
        return dispatcher.dispatchReceipt(dispatchJob(receipts.current), FileParseRemoteStageDispatchJobPayload.of(receipts.current));
    }

    private static AsyncJob dispatchJob(FileParseStageReceiptSnapshot receipt) {
        var payload = FileParseRemoteStageDispatchJobPayload.of(receipt);
        var job = AsyncJob.create(TENANT_ID, SOURCE_APP_ID, 9002L, FileParseRemoteStageDispatchJobPayload.JOB_TYPE,
                FileParseRemoteStageDispatchJobPayload.BIZ_TYPE, receipt.receiptId().toString(), payload.toMap(), 3, null,
                AsyncJobTriggerMode.MANUAL, 0, Duration.ofMinutes(5), "fixture", NOW.minusSeconds(2));
        job.markRunning(NOW.minusSeconds(1));
        return job;
    }

    private static FileParseStageReceiptSnapshot remoteReceipt() {
        return remoteReceipt(NOW.plus(Duration.ofMinutes(5)));
    }

    private static FileParseStageReceiptSnapshot remoteReceipt(Instant callbackDeadline) {
        return remoteReceipt(callbackDeadline, Map.of());
    }

    private static FileParseStageReceiptSnapshot remoteReceipt(
            Instant callbackDeadline,
            Map<String, Object> safeMetrics
    ) {
        return new FileParseStageReceiptSnapshot(
                5001L,
                TENANT_ID,
                SOURCE_APP_ID,
                REQUEST_ID,
                JOB_ID,
                FileParseStageCode.EXTRACT,
                3,
                "document.extract",
                "v1",
                1,
                1,
                "3".repeat(64),
                FileParseExecutionTarget.MANAGED_FUNCTION,
                "fp-5001",
                FileParseStageReceiptStatus.DISPATCH_PENDING,
                INPUT_DIGEST,
                null,
                Map.of("INPUT", inputRef()),
                Map.of("EXTRACTED_JSON", outputUploadRef()),
                safeMetrics,
                null,
                false,
                callbackDeadline,
                NOW.minusSeconds(10),
                null,
                null,
                0
        , 0L, null, null, null, Map.of(), null);
    }

    private static Map<String, Object> inputRef() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("fileCode", "file-input-1");
        values.put("artifactRole", "INPUT");
        values.put("safeFilename", "input.pdf");
        values.put("contentType", "application/pdf");
        values.put("sizeBytes", 4096L);
        values.put("checksumSha256", INPUT_CHECKSUM);
        return Map.copyOf(values);
    }

    private static Map<String, Object> outputUploadRef() {
        return outputUploadRef("file-output-1",
                "EXTRACTED_JSON",
                List.of("application/json"),
                true,
                "extracted-json");
    }

    private static Map<String, Object> outputUploadRef(String fileCode,
                String artifactRole,
                List<String> allowedContentTypes,
                boolean required,
                String slotCode) {
        Map<String, Object> values = new LinkedHashMap<>();

        values.put("fileCode", fileCode);
        values.put("artifactRole", artifactRole);
        values.put("allowedContentTypes", allowedContentTypes);
        values.put("maximumBytes", 1_048_576L);
        values.put("required", required);
        values.put("slotCode", slotCode);
        values.put("expiresAt", NOW.plus(Duration.ofMinutes(10)).toString());
        return Map.copyOf(values);
    }

    private static void assertNoAuthorizationMaterial(Map<String, Object> payload) {
        String serialized = payload.toString().toLowerCase();
        assertThat(serialized).doesNotContain("url");
        assertThat(serialized).doesNotContain("header");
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

    private static final class InMemoryReceiptRepository extends io.saasforge.fileparsing.StageOutputMemory {

        private final List<FileParseStageReceiptSnapshot> claimed = new ArrayList<>();
        private final boolean claimByIdEnabled;
        private FileParseStageReceiptSnapshot current;

        private InMemoryReceiptRepository(FileParseStageReceiptSnapshot current) {
            this(current, true);
        }

        private InMemoryReceiptRepository(FileParseStageReceiptSnapshot current, boolean claimByIdEnabled) {
            this.current = current;
            this.claimByIdEnabled = claimByIdEnabled;
        }

        @Override
        public void save(FileParseStageReceiptSnapshot receipt) {
            this.current = receipt;
        }

        @Override
        public List<FileParseStageReceiptSnapshot> claimDispatchPending(Long tenantId, Long sourceAppId, int limit) {
            if (claimed.isEmpty()
                    && current.tenantId().equals(tenantId)
                    && current.sourceAppId().equals(sourceAppId)
                    && current.status() == FileParseStageReceiptStatus.DISPATCH_PENDING) {
                claimed.add(current);
                return List.of(current);
            }
            return List.of();
        }

        @Override
        public Optional<FileParseStageReceiptSnapshot> claimDispatchPendingById(
                Long tenantId,
                Long sourceAppId,
                Long receiptId
        ) {
            if (claimByIdEnabled
                    && claimed.isEmpty()
                    && current.tenantId().equals(tenantId)
                    && current.sourceAppId().equals(sourceAppId)
                    && current.receiptId().equals(receiptId)
                    && current.status() == FileParseStageReceiptStatus.DISPATCH_PENDING) {
                claimed.add(current);
                return java.util.Optional.of(current);
            }
            return Optional.empty();
        }

        @Override
        public Optional<FileParseStageReceiptSnapshot> findById(
                Long tenantId,
                Long sourceAppId,
                Long receiptId
        ) {
            if (current.tenantId().equals(tenantId)
                    && current.sourceAppId().equals(sourceAppId)
                    && current.receiptId().equals(receiptId)) {
                return Optional.of(current);
            }
            return Optional.empty();
        }

        @Override
        public boolean transitionDispatchPending(
                Long tenantId,
                Long receiptId,
                long expectedVersionNo,
                FileParseStageReceiptStatus nextStatus,
                Instant dispatchedAt,
                String errorCode,
                boolean retryable,
                Map<String, Object> safeMetrics
        ) {
            if (!current.tenantId().equals(tenantId)
                    || !current.receiptId().equals(receiptId)
                    || current.versionNo() != expectedVersionNo
                    || current.status() != FileParseStageReceiptStatus.DISPATCH_PENDING) {
                return false;
            }
            current = new FileParseStageReceiptSnapshot(
                    current.receiptId(),
                    current.tenantId(),
                    current.sourceAppId(),
                    current.requestId(),
                    current.asyncJobId(),
                    current.stageCode(),
                    current.stageOrder(),
                    current.processorCode(),
                    current.processorVersion(),
                    current.stageAttempt(),
                    current.jobAttempt(),
                    current.stageIdempotencyKey(),
                    current.executionTarget(),
                    current.invocationCode(),
                    nextStatus,
                    current.inputDigest(),
                    current.outputDigest(),
                    current.inputArtifactRefs(),
                    current.outputArtifactRefs(),
                    safeMetrics,
                    errorCode,
                    retryable,
                    current.callbackDeadline(),
                    current.createdAt(),
                    dispatchedAt,
                    nextStatus == FileParseStageReceiptStatus.FAILED ? dispatchedAt : null,
                    current.versionNo() + 1
            , 0L, null, null, null, Map.of(), null);
            return true;
        }
    }
}
