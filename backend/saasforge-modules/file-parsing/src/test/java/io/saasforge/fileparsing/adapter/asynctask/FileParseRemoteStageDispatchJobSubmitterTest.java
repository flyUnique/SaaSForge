package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseRemoteStageDispatchJobSubmitterTest {

    private static final Long TENANT_ID = 7L;
    private static final Long SOURCE_APP_ID = 11L;
    private static final Long JOB_ID = 9001L;
    private static final Long REQUEST_ID = 301L;
    private static final Long RECEIPT_ID = 5001L;
    private static final Instant NOW = Instant.parse("2026-08-23T12:00:00Z");
    private static final String INPUT_DIGEST = "1".repeat(64);

    @Test
    void submitsDispatchAsInternalAsyncJobWithParentRequesterAndConfigurableTrigger() {
        AsyncJobService asyncJobService = mock(AsyncJobService.class);
        when(asyncJobService.submitOrGet(any(SubmitAsyncJobCommand.class), any(AsyncJobRequester.class)))
                .thenReturn(dispatchJob());
        FileParsingProperties properties = new FileParsingProperties();
        properties.getRemoteDispatch().setTriggerMode(AsyncJobTriggerMode.MQ);
        properties.getRemoteDispatch().setMaxAttempts(5);
        properties.getRemoteDispatch().setTimeout(Duration.ofMinutes(4));
        FileParseRemoteStageDispatchJobSubmitter submitter =
                new FileParseRemoteStageDispatchJobSubmitter(asyncJobService, properties);

        submitter.submit(parentJob(), receipt());

        ArgumentCaptor<SubmitAsyncJobCommand> commandCaptor = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        ArgumentCaptor<AsyncJobRequester> requesterCaptor = ArgumentCaptor.forClass(AsyncJobRequester.class);
        verify(asyncJobService).submitOrGet(commandCaptor.capture(), requesterCaptor.capture());
        SubmitAsyncJobCommand command = commandCaptor.getValue();
        assertThat(command.tenantId()).isEqualTo(TENANT_ID);
        assertThat(command.sourceAppId()).isEqualTo(SOURCE_APP_ID);
        assertThat(command.jobType()).isEqualTo(FileParseRemoteStageDispatchAsyncJobHandler.JOB_TYPE);
        assertThat(command.bizType()).isEqualTo("FILE_PARSE_STAGE_RECEIPT");
        assertThat(command.bizId()).isEqualTo(RECEIPT_ID.toString());
        assertThat(command.idempotencyKey()).isEqualTo("file-parsing:remote-dispatch:11:5001");
        assertThat(command.triggerMode()).isEqualTo(AsyncJobTriggerMode.MQ);
        assertThat(command.maxAttempts()).isEqualTo(5);
        assertThat(command.timeout()).isEqualTo(Duration.ofMinutes(4));
        assertThat(command.payload())
                .containsEntry("requestId", REQUEST_ID.toString())
                .containsEntry("parentAsyncJobId", JOB_ID.toString())
                .containsEntry("receiptId", RECEIPT_ID.toString())
                .containsEntry("invocationCode", "fp-5001")
                .containsEntry("stageCode", "EXTRACT")
                .containsEntry("stageAttempt", 1)
                .containsEntry("jobAttempt", 1);
        assertNoAuthorizationMaterial(command.payload());
        assertThat(requesterCaptor.getValue())
                .isEqualTo(new AsyncJobRequester(PrincipalType.SYS_USER, 88L));
    }

    @Test
    void skipsSubmittingDispatchJobWhenRemoteDispatchIsDisabled() {
        AsyncJobService asyncJobService = mock(AsyncJobService.class);
        FileParsingProperties properties = new FileParsingProperties();
        properties.getRemoteDispatch().setEnabled(false);
        FileParseRemoteStageDispatchJobSubmitter submitter =
                new FileParseRemoteStageDispatchJobSubmitter(asyncJobService, properties);

        submitter.submit(parentJob(), receipt());

        verifyNoInteractions(asyncJobService);
    }

    private static AsyncJob parentJob() {
        AsyncJob job = AsyncJob.create(
                TENANT_ID,
                SOURCE_APP_ID,
                JOB_ID,
                new AsyncJobRequester(PrincipalType.SYS_USER, 88L),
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
                3,
                Duration.ofMinutes(10),
                "trace-1",
                NOW.minusSeconds(10)
        );
        job.markRunning(NOW.minusSeconds(1));
        return job;
    }

    private static AsyncJob dispatchJob() {
        return AsyncJob.create(
                TENANT_ID,
                SOURCE_APP_ID,
                9101L,
                FileParseRemoteStageDispatchAsyncJobHandler.JOB_TYPE,
                "FILE_PARSE_STAGE_RECEIPT",
                RECEIPT_ID.toString(),
                Map.of("receiptId", RECEIPT_ID.toString()),
                5,
                null,
                AsyncJobTriggerMode.MQ,
                3,
                Duration.ofMinutes(4),
                "trace-1",
                NOW
        );
    }

    private static FileParseStageReceiptSnapshot receipt() {
        return new FileParseStageReceiptSnapshot(
                RECEIPT_ID,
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
                "stage-key",
                FileParseExecutionTarget.MANAGED_FUNCTION,
                "fp-5001",
                FileParseStageReceiptStatus.DISPATCH_PENDING,
                INPUT_DIGEST,
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                null,
                false,
                NOW.plus(Duration.ofMinutes(5)),
                NOW,
                null,
                null,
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
}
