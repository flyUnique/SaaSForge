package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparation;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPrepared;
import io.saasforge.file.application.CreateInternalFileUploadCommand;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileUploadResult;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStageDispatchSubmitter;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStagePreparationService;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseWaitingCallbackPreparationHookTest {

    private static final Long TENANT_ID = 7L;
    private static final Long SOURCE_APP_ID = 11L;
    private static final Long JOB_ID = 9001L;
    private static final Long REQUEST_ID = 301L;
    private static final Instant NOW = Instant.parse("2026-08-23T12:00:00Z");
    private static final String INPUT_DIGEST = "1".repeat(64);
    private static final String INPUT_CHECKSUM = "2".repeat(64);

    @Test
    void acceptsOriginalJobDigestWhenNoSucceededUpstreamReceiptExistsAndPersistsSafeEvidence() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository();
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        when(internalArtifacts.createUpload(any(CreateInternalFileUploadCommand.class)))
                .thenReturn(new InternalFileUploadResult(
                        "file-output-1",
                        NOW.plus(Duration.ofMinutes(10)),
                        1_048_576L
                ));
        FileParseRemoteStageDispatchSubmitter dispatchSubmitter = mock(FileParseRemoteStageDispatchSubmitter.class);
        FileParseWaitingCallbackPreparationHook hook = new FileParseWaitingCallbackPreparationHook(
                new FileParseRemoteStagePreparationService(
                        receipts,
                        internalArtifacts,
                        new AtomicLong(5001)::getAndIncrement,
                        () -> dispatchSubmitter
                )
        );

        AsyncJob job = runningJob();
        AsyncJobWaitingCallbackPrepared prepared = hook.prepare(
                job,
                new AsyncJobWaitingCallbackPreparation("file_parse_stage", preparationPayload()),
                NOW
        );

        assertThat(prepared.evidenceStepName()).isEqualTo("prepare-cloud-function-1-extract");
        assertThat(prepared.safeEvidence()).containsEntry("receiptId", "5001");
        assertThat(prepared.safeEvidence()).containsEntry("invocationCode", "fp-5001");
        assertThat(prepared.safeEvidence()).containsEntry("stageCode", "EXTRACT");
        assertNoAuthorizationMaterial(prepared.safeEvidence());

        FileParseStageReceiptSnapshot receipt = receipts.saved.getFirst();
        assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.DISPATCH_PENDING);
        assertThat(receipt.tenantId()).isEqualTo(TENANT_ID);
        assertThat(receipt.sourceAppId()).isEqualTo(SOURCE_APP_ID);
        assertThat(receipt.asyncJobId()).isEqualTo(JOB_ID);
        assertThat(receipt.requestId()).isEqualTo(REQUEST_ID);
        assertThat(receipt.invocationCode()).isEqualTo("fp-5001");
        assertThat(receipt.stageCode()).isEqualTo(FileParseStageCode.EXTRACT);
        assertThat(receipt.inputDigest()).isEqualTo(INPUT_DIGEST);
        assertThat(receipt.callbackDeadline()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
        assertThat(receipt.outputArtifactRefs()).containsKey("file-output-1");
        @SuppressWarnings("unchecked")
        Map<String, Object> outputUpload =
                (Map<String, Object>) receipt.outputArtifactRefs().get("file-output-1");
        assertThat(outputUpload)
                .containsEntry("artifactRole", "EXTRACTED_JSON")
                .containsEntry("required", true)
                .containsEntry("slotCode", "extracted-json");
        assertNoAuthorizationMaterial(receipt.inputArtifactRefs());
        assertNoAuthorizationMaterial(receipt.outputArtifactRefs());
        assertNoAuthorizationMaterial(receipt.safeMetrics());

        ArgumentCaptor<CreateInternalFileUploadCommand> commandCaptor =
                ArgumentCaptor.forClass(CreateInternalFileUploadCommand.class);
        verify(internalArtifacts).createUpload(commandCaptor.capture());
        assertThat(commandCaptor.getValue().tenantId()).isEqualTo(TENANT_ID);
        assertThat(commandCaptor.getValue().targetBinding().bizType()).isEqualTo("FILE_PARSE_REQUEST");
        assertThat(commandCaptor.getValue().targetBinding().bizId()).isEqualTo(REQUEST_ID.toString());
        assertThat(commandCaptor.getValue().targetBinding().bizRole()).isEqualTo("EXTRACTED_JSON");
        assertThat(outputUpload).containsEntry("allowedContentTypes", List.of("application/json"));
        assertThat(commandCaptor.getValue().sourceAppId()).isEqualTo(SOURCE_APP_ID);
        assertThat(commandCaptor.getValue().maximumBytes()).isEqualTo(1_048_576L);

        verify(dispatchSubmitter).submit(job, receipt);
    }

    @Test
    void capsDefaultPreprocessRemoteOutputUploadsWithinResourceProfileBudget() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository();
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        AtomicLong uploadSequence = new AtomicLong(1L);
        when(internalArtifacts.createUpload(any(CreateInternalFileUploadCommand.class)))
                .thenAnswer(invocation -> {
                    CreateInternalFileUploadCommand command = invocation.getArgument(0);
                    long sequence = uploadSequence.getAndIncrement();
                    return new InternalFileUploadResult(
                            "file-output-" + sequence,
                            NOW.plus(Duration.ofMinutes(10)),
                            command.maximumBytes()
                    );
                });
        FileParseWaitingCallbackPreparationHook hook = new FileParseWaitingCallbackPreparationHook(
                preparationService(receipts, internalArtifacts)
        );

        AsyncJobWaitingCallbackPrepared prepared = hook.prepare(
                runningJob(),
                new AsyncJobWaitingCallbackPreparation("file_parse_stage", preprocessPreparationPayload()),
                NOW
        );

        assertThat(prepared.safeEvidence()).containsEntry("receiptId", "5001");
        FileParseStageReceiptSnapshot receipt = receipts.saved.getFirst();
        assertThat(receipt.outputArtifactRefs()).hasSize(4);
        List<Map<String, Object>> outputRefs = receipt.outputArtifactRefs().values().stream()
                .map(FileParseWaitingCallbackPreparationHookTest::objectMap)
                .toList();
        assertThat(outputRefs)
                .extracting(ref -> ref.get("artifactRole"))
                .contains("PREPROCESS_PAGE");

        ArgumentCaptor<CreateInternalFileUploadCommand> commandCaptor =
                ArgumentCaptor.forClass(CreateInternalFileUploadCommand.class);
        verify(internalArtifacts, times(4)).createUpload(commandCaptor.capture());
        assertThat(commandCaptor.getAllValues())
                .extracting(command -> command.targetBinding().bizRole())
                .contains("PREPROCESS_PAGE");
    }

    @Test
    void duplicatePreparationReusesStoredInvocationCode() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository();
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        when(internalArtifacts.createUpload(any(CreateInternalFileUploadCommand.class)))
                .thenReturn(new InternalFileUploadResult(
                        "file-output-1",
                        NOW.plus(Duration.ofMinutes(10)),
                        1_048_576L
                ));
        FileParseWaitingCallbackPreparationHook hook = new FileParseWaitingCallbackPreparationHook(
                preparationService(receipts, internalArtifacts)
        );

        AsyncJobWaitingCallbackPrepared first = hook.prepare(
                runningJob(),
                new AsyncJobWaitingCallbackPreparation("file_parse_stage", preparationPayload()),
                NOW
        );
        AsyncJobWaitingCallbackPrepared second = hook.prepare(
                runningJob(),
                new AsyncJobWaitingCallbackPreparation("file_parse_stage", preparationPayload()),
                NOW.plusSeconds(1)
        );

        assertThat(second.safeEvidence()).containsEntry("receiptId", first.safeEvidence().get("receiptId"));
        assertThat(second.safeEvidence()).containsEntry("invocationCode", first.safeEvidence().get("invocationCode"));
        assertThat(receipts.saved).hasSize(1);
        verify(internalArtifacts, times(1)).createUpload(any(CreateInternalFileUploadCommand.class));
    }

    @Test
    void acceptsLatestSucceededUpstreamReceiptDigestForLaterAsyncStage() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository();
        receipts.saved.add(succeededReceipt(4000L, FileParseStageCode.INPUT_VALIDATE, 1, "c".repeat(64)));
        receipts.saved.add(succeededReceipt(4001L, FileParseStageCode.PREPROCESS, 2, "b".repeat(64)));
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        when(internalArtifacts.createUpload(any(CreateInternalFileUploadCommand.class)))
                .thenReturn(outputUpload());
        FileParseWaitingCallbackPreparationHook hook = new FileParseWaitingCallbackPreparationHook(
                preparationService(receipts, internalArtifacts)
        );

        AsyncJobWaitingCallbackPrepared prepared = hook.prepare(
                runningJob(),
                new AsyncJobWaitingCallbackPreparation(
                        "file_parse_stage",
                        preparationPayload(FileParseStageCode.EXTRACT, 3, "b".repeat(64))
                ),
                NOW
        );

        assertThat(prepared.safeEvidence()).containsEntry("inputDigest", "b".repeat(64));
        assertThat(receipts.saved).hasSize(3);
        assertThat(receipts.saved.getLast().inputDigest()).isEqualTo("b".repeat(64));
    }

    @Test
    void rejectsDigestThatDoesNotMatchJobOrSucceededUpstreamReceipt() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository();
        receipts.saved.add(succeededReceipt(4000L, FileParseStageCode.INPUT_VALIDATE, 1, "c".repeat(64)));
        receipts.saved.add(succeededReceipt(4001L, FileParseStageCode.PREPROCESS, 2, "b".repeat(64)));
        FileParseWaitingCallbackPreparationHook hook = new FileParseWaitingCallbackPreparationHook(
                new FileParseRemoteStagePreparationService(
                        receipts,
                        mock(InternalArtifactApplicationService.class),
                        new AtomicLong(5001)::getAndIncrement,
                        () -> (sourceJob, receipt) -> { }
                )
        );

        assertThatThrownBy(() -> hook.prepare(
                runningJob(),
                new AsyncJobWaitingCallbackPreparation(
                        "file_parse_stage",
                        preparationPayload(FileParseStageCode.EXTRACT, 3, "c".repeat(64))
                ),
                NOW
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("input digest");
    }

    @Test
    void rejectsOriginalJobDigestWhenSucceededUpstreamReceiptExists() {
        InMemoryReceiptRepository receipts = new InMemoryReceiptRepository();
        receipts.saved.add(succeededReceipt(4001L, FileParseStageCode.PREPROCESS, 2, "b".repeat(64)));
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        when(internalArtifacts.createUpload(any(CreateInternalFileUploadCommand.class)))
                .thenReturn(outputUpload());
        FileParseWaitingCallbackPreparationHook hook = new FileParseWaitingCallbackPreparationHook(
                preparationService(receipts, internalArtifacts)
        );

        assertThatThrownBy(() -> hook.prepare(
                runningJob(),
                new AsyncJobWaitingCallbackPreparation(
                        "file_parse_stage",
                        preparationPayload(FileParseStageCode.EXTRACT, 3, INPUT_DIGEST)
                ),
                NOW
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("input digest");
    }

    private static FileParseRemoteStagePreparationService preparationService(
            FileParseStageReceiptRepository receipts,
            InternalArtifactApplicationService internalArtifacts
    ) {
        return new FileParseRemoteStagePreparationService(
                receipts,
                internalArtifacts,
                new AtomicLong(5001)::getAndIncrement,
                () -> (sourceJob, receipt) -> { }
        );
    }

    private static AsyncJob runningJob() {
        AsyncJob job = AsyncJob.create(
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID,
                FileParseRequestSubmissionService.JOB_TYPE,
                "FILE_PARSE_REQUEST",
                REQUEST_ID.toString(),
                Map.of(
                        "requestId", REQUEST_ID.toString(),
                        "inputFileCode", "file-input-1",
                        "inputDigest", INPUT_DIGEST
                ),
                3,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                Duration.ofMinutes(10),
                "trace-1",
                NOW.minusSeconds(10)
        );
        job.markRunning(NOW.minusSeconds(1));
        return job;
    }

    private static Map<String, Object> preparationPayload() {
        return preparationPayload(FileParseStageCode.EXTRACT, 3, INPUT_DIGEST);
    }

    private static Map<String, Object> preparationPayload(
            FileParseStageCode stageCode,
            int stageOrder,
            String inputDigest
    ) {
        Map<String, Object> file = new LinkedHashMap<>();
        file.put("fileCode", "file-input-1");
        file.put("artifactRole", "INPUT");
        file.put("safeFilename", "input.pdf");
        file.put("contentType", "application/pdf");
        file.put("sizeBytes", 4096L);
        file.put("checksumSha256", INPUT_CHECKSUM);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("requestId", REQUEST_ID.toString());
        payload.put("profileVersionId", "201");
        payload.put("requestVersion", 1L);
        payload.put("stageCode", stageCode.name());
        payload.put("stageOrder", stageOrder);
        payload.put("stageAttempt", 1);
        payload.put("inputDigest", inputDigest);
        payload.put("deadlineAt", NOW.plus(Duration.ofMinutes(5)).toString());
        payload.put("processorCode", "document.extract");
        payload.put("processorVersion", "v1");
        payload.put("file", file);
        return Map.copyOf(payload);
    }

    private static Map<String, Object> preprocessPreparationPayload() {
        Map<String, Object> payload = new LinkedHashMap<>(preparationPayload(
                FileParseStageCode.PREPROCESS,
                1,
                INPUT_DIGEST
        ));
        payload.put("processorCode", "builtin.document-preprocess");
        payload.put("processorVersion", "1");
        payload.put("safeParameters", Map.of(
                "maximumPages", 3,
                "maximumArtifacts", 4,
                "maximumBytes", 2_097_152L,
                "timeoutSeconds", 120
        ));
        payload.put("outputArtifactRoles", List.of("ARCHIVE_MEMBER", "PREPROCESS_PAGE", "NATIVE_TEXT"));
        return Map.copyOf(payload);
    }

    private static InternalFileUploadResult outputUpload() {
        return new InternalFileUploadResult(
                "file-output-1",
                NOW.plus(Duration.ofMinutes(10)),
                1_048_576L
        );
    }

    private static FileParseStageReceiptSnapshot succeededReceipt(
            Long receiptId,
            FileParseStageCode stageCode,
            int stageOrder,
            String outputDigest
    ) {
        return new FileParseStageReceiptSnapshot(
                receiptId,
                TENANT_ID,
                SOURCE_APP_ID,
                REQUEST_ID,
                JOB_ID,
                stageCode,
                stageOrder,
                "document." + stageCode.name().toLowerCase(),
                "v1",
                1,
                1,
                "receipt-" + receiptId,
                FileParseExecutionTarget.IN_PROCESS,
                "fp-" + receiptId,
                FileParseStageReceiptStatus.SUCCEEDED,
                INPUT_DIGEST,
                outputDigest,
                Map.of(),
                Map.of(),
                Map.of(),
                null,
                false,
                NOW.plus(Duration.ofMinutes(5)),
                NOW.minusSeconds(5),
                NOW.minusSeconds(4),
                NOW.minusSeconds(3),
                0
        , 0L, null, null, null, Map.of(), null);
    }

    private static void assertNoAuthorizationMaterial(Map<String, Object> payload) {
        String serialized = payload.toString().toLowerCase();
        assertThat(serialized).doesNotContain("url");
        assertThat(serialized).doesNotContain("header");
        assertThat(serialized).doesNotContain("token");
        assertThat(serialized).doesNotContain("authorization");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> objectMap(Object value) {
        assertThat(value).isInstanceOf(Map.class);
        return (Map<String, Object>) value;
    }

    private static final class InMemoryReceiptRepository extends io.saasforge.fileparsing.StageOutputMemory {

        private final List<FileParseStageReceiptSnapshot> saved = new ArrayList<>();

        @Override
        public void save(FileParseStageReceiptSnapshot receipt) {
            saved.add(receipt);
        }

        @Override
        public List<FileParseStageReceiptSnapshot> claimDispatchPending(Long tenantId, Long sourceAppId, int limit) {
            return saved.stream()
                    .filter(receipt -> receipt.tenantId().equals(tenantId))
                    .filter(receipt -> receipt.sourceAppId().equals(sourceAppId))
                    .filter(receipt -> receipt.status() == FileParseStageReceiptStatus.DISPATCH_PENDING)
                    .limit(limit)
                    .toList();
        }

        @Override
        public Optional<FileParseStageReceiptSnapshot> findByStageAttempt(
                Long tenantId,
                Long sourceAppId,
                Long requestId,
                FileParseStageCode stageCode,
                int stageAttempt
        ) {
            return saved.stream()
                    .filter(receipt -> receipt.tenantId().equals(tenantId))
                    .filter(receipt -> receipt.sourceAppId().equals(sourceAppId))
                    .filter(receipt -> receipt.requestId().equals(requestId))
                    .filter(receipt -> receipt.stageCode() == stageCode)
                    .filter(receipt -> receipt.stageAttempt() == stageAttempt)
                    .findFirst();
        }

        @Override
        public List<FileParseStageReceiptSnapshot> findByRequestId(
                Long tenantId,
                Long sourceAppId,
                Long requestId
        ) {
            return saved.stream()
                    .filter(receipt -> receipt.tenantId().equals(tenantId))
                    .filter(receipt -> receipt.sourceAppId().equals(sourceAppId))
                    .filter(receipt -> receipt.requestId().equals(requestId))
                    .toList();
        }
    }
}
