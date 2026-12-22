package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultOutcome;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.fileparsing.application.pipeline.FileParseStageDispatchResult;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStageDispatchJobPayload;
import io.saasforge.fileparsing.application.pipeline.FileParseStageDispatcher;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseRemoteStageDispatchAsyncJobHandlerTest {

    private static final Long TENANT_ID = 7L;
    private static final Long SOURCE_APP_ID = 11L;
    private static final Long RECEIPT_ID = 5001L;
    private static final Instant NOW = Instant.parse("2026-08-23T12:00:00Z");

    @ParameterizedTest
    @MethodSource("invalidReceiptIds")
    void rejectsLooseReceiptIdBeforeClaimingOrDispatching(Object receiptId) {
        var dispatcher = mock(FileParseStageDispatcher.class);
        when(dispatcher.dispatchReceipt(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(FileParseStageDispatchResult.dispatched(RECEIPT_ID,
                        FileParseStageReceiptStatus.WAITING_CALLBACK, Map.of()));
        var handler = new FileParseRemoteStageDispatchAsyncJobHandler(dispatcher);

        var result = handler.handle(dispatchJob(Map.of("receiptId", receiptId)));

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isFalse();
        verifyNoInteractions(dispatcher);
    }

    private static Stream<Object> invalidReceiptIds() {
        return Stream.of(5001L, 5001.9, "05001", "+5001", "0", "-1");
    }

    @Test
    void dispatchesReceiptReferencedByAsyncJobPayload() {
        FileParseStageDispatcher dispatcher = mock(FileParseStageDispatcher.class);
        var job = dispatchJob(Map.of("receiptId", RECEIPT_ID.toString()));
        when(dispatcher.dispatchReceipt(job, dispatchPayload()))
                .thenReturn(FileParseStageDispatchResult.dispatched(
                        RECEIPT_ID,
                        FileParseStageReceiptStatus.WAITING_CALLBACK,
                        Map.of("providerRequestId", "runtime-1")
                ));
        FileParseRemoteStageDispatchAsyncJobHandler handler =
                new FileParseRemoteStageDispatchAsyncJobHandler(dispatcher);

        AsyncJobResult result = handler.handle(job);

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.SUCCEEDED);
        assertThat(result.resultPayload())
                .containsEntry("receiptId", RECEIPT_ID.toString())
                .containsEntry("receiptStatus", "WAITING_CALLBACK")
                .containsEntry("dispatched", true);
        assertThat(result.resultPayload().toString().toLowerCase()).doesNotContain("token");
        verify(dispatcher).dispatchReceipt(job, dispatchPayload());
    }

    @Test
    void rejectsMalformedReceiptReferenceWithoutRetryingForever() {
        FileParseRemoteStageDispatchAsyncJobHandler handler =
                new FileParseRemoteStageDispatchAsyncJobHandler(mock(FileParseStageDispatcher.class));

        AsyncJobResult result = handler.handle(dispatchJob(Map.of("receiptId", "not-a-number")));

        assertThat(result.outcome()).isEqualTo(AsyncJobResultOutcome.FAILED);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).contains("receiptId");
    }

    private static AsyncJob dispatchJob(Map<String, Object> payload) {
        Map<String, Object> complete = new LinkedHashMap<>(dispatchPayload().toMap());
        complete.putAll(payload);
        return AsyncJob.create(
                TENANT_ID,
                SOURCE_APP_ID,
                9101L,
                FileParseRemoteStageDispatchAsyncJobHandler.JOB_TYPE,
                "FILE_PARSE_STAGE_RECEIPT",
                RECEIPT_ID.toString(),
                complete,
                3,
                "file-parsing:remote-dispatch:11:5001",
                AsyncJobTriggerMode.THREAD,
                0,
                Duration.ofMinutes(5),
                "trace-1",
                NOW
        );
    }

    private static FileParseRemoteStageDispatchJobPayload dispatchPayload() {
        return new FileParseRemoteStageDispatchJobPayload(301L, 9001L, RECEIPT_ID, "invocation-5001",
                FileParseStageCode.EXTRACT, 3, 1, 1);
    }
}
