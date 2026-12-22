package io.saasforge.fileparsing.core;

import io.saasforge.fileparsing.core.request.FileParseRequest;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParsingWorkspaceModelTest {

    @Test
    void requestCanMoveThroughProcessingCallbackConfirmationAndPartialReady() {
        FileParseRequest request = FileParseRequest.created(1L);

        request.markProcessing(FileParseStageCode.PREPROCESS);
        request.markWaitingCallback(10L);
        request.resumeProcessing(FileParseStageCode.PREPROCESS);
        request.markWaitingConfirmation(20L);
        request.resumeProcessing(FileParseStageCode.EXTRACT);
        request.markPartiallyReady(1, 1, 1);

        assertThat(request.status()).isEqualTo(FileParseRequestStatus.PARTIALLY_READY);
        assertThat(request.versionNo()).isEqualTo(6);
    }

    @Test
    void acceptedRequestCannotReturnToProcessing() {
        FileParseRequest request = FileParseRequest.created(1L);
        request.markProcessing(FileParseStageCode.BUILD_CANDIDATE);
        request.markCandidateReady(1, 0);
        request.acceptAll();

        assertThatThrownBy(() -> request.markProcessing(FileParseStageCode.EXTRACT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("terminal");
    }

    @Test
    void requestRetainsActiveCheckpointOnlyWhileWaitingForConfirmation() {
        FileParseRequest request = FileParseRequest.created(1L);
        request.markProcessing(FileParseStageCode.PREPROCESS);

        request.markWaitingConfirmation(20L);

        assertThat(request.activeCheckpointId()).isEqualTo(20L);
        request.resumeProcessing(FileParseStageCode.EXTRACT);
        assertThat(request.activeCheckpointId()).isNull();
        assertThatThrownBy(() -> FileParseRequest.rehydrate(
                1L,
                FileParseRequestStatus.CREATED,
                20L,
                2L
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("activeCheckpointId");
    }

    @Test
    void failedRequestClearsActiveCheckpointAfterWaitingForConfirmation() {
        FileParseRequest request = waitingForConfirmation(1L);

        request.fail();

        assertThat(request.status()).isEqualTo(FileParseRequestStatus.FAILED);
        assertThat(request.activeCheckpointId()).isNull();
    }

    @Test
    void cancelledRequestClearsActiveCheckpointAfterWaitingForConfirmation() {
        FileParseRequest request = waitingForConfirmation(2L);

        request.cancel();

        assertThat(request.status()).isEqualTo(FileParseRequestStatus.CANCELLED);
        assertThat(request.activeCheckpointId()).isNull();
    }

    private static FileParseRequest waitingForConfirmation(Long requestId) {
        FileParseRequest request = FileParseRequest.created(requestId);
        request.markProcessing(FileParseStageCode.PREPROCESS);
        request.markWaitingConfirmation(20L);
        return request;
    }
}
