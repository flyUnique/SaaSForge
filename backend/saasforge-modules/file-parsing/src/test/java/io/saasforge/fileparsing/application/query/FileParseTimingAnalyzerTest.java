package io.saasforge.fileparsing.application.query;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseTimingAnalyzerTest {

    private static final Instant CREATED_AT = Instant.parse("2026-09-18T00:00:00Z");

    @Test
    void analyzesCompletedRequestAcrossStageRetriesAndReviewWait() {
        FileParseRequestSnapshot request = request(
                CREATED_AT.plusSeconds(120),
                CREATED_AT.plusSeconds(600)
        );
        List<FileParseStageReceiptSnapshot> receipts = List.of(
                receipt(FileParseStageCode.EXTRACT, 1, FileParseStageReceiptStatus.FAILED, 10, 40),
                receipt(FileParseStageCode.EXTRACT, 2, FileParseStageReceiptStatus.SUCCEEDED, 50, 110),
                receipt(FileParseStageCode.NORMALIZE, 1, FileParseStageReceiptStatus.SUCCEEDED, 110, 115)
        );

        FileParseTimingAnalysisView analysis = FileParseTimingAnalyzer.analyze(
                request,
                receipts,
                CREATED_AT.plusSeconds(1_200)
        );

        assertThat(analysis.parseElapsedMs()).isEqualTo(120_000L);
        assertThat(analysis.lifecycleElapsedMs()).isEqualTo(600_000L);
        assertThat(analysis.stageElapsedMs()).isEqualTo(95_000L);
        assertThat(analysis.interStageWaitMs()).isEqualTo(25_000L);
        assertThat(analysis.slowestStageCode()).isEqualTo("EXTRACT");
        assertThat(analysis.slowestStageElapsedMs()).isEqualTo(90_000L);
        assertThat(analysis.stages()).containsExactly(
                new FileParseStageTimingView("EXTRACT", 2, 90_000L, "SUCCEEDED"),
                new FileParseStageTimingView("NORMALIZE", 1, 5_000L, "SUCCEEDED")
        );
    }

    @Test
    void usesCalculationTimeForActiveRequestAndStage() {
        Instant calculatedAt = CREATED_AT.plusSeconds(80);
        FileParseRequestSnapshot request = request(null, null);
        FileParseStageReceiptSnapshot active = receipt(
                FileParseStageCode.PREPROCESS,
                1,
                FileParseStageReceiptStatus.WAITING_CALLBACK,
                20,
                null
        );

        FileParseTimingAnalysisView analysis = FileParseTimingAnalyzer.analyze(
                request,
                List.of(active),
                calculatedAt
        );

        assertThat(analysis.calculatedAt()).isEqualTo(calculatedAt);
        assertThat(analysis.parseElapsedMs()).isEqualTo(80_000L);
        assertThat(analysis.lifecycleElapsedMs()).isEqualTo(80_000L);
        assertThat(analysis.stageElapsedMs()).isEqualTo(60_000L);
        assertThat(analysis.interStageWaitMs()).isEqualTo(20_000L);
        assertThat(analysis.stages()).containsExactly(
                new FileParseStageTimingView("PREPROCESS", 1, 60_000L, "WAITING_CALLBACK")
        );
    }

    private static FileParseRequestSnapshot request(Instant candidateReadyAt, Instant terminalAt) {
        FileParseRequestSnapshot request = mock(FileParseRequestSnapshot.class);
        when(request.createdAt()).thenReturn(CREATED_AT);
        when(request.candidateReadyAt()).thenReturn(candidateReadyAt);
        when(request.terminalAt()).thenReturn(terminalAt);
        return request;
    }

    private static FileParseStageReceiptSnapshot receipt(
            FileParseStageCode stageCode,
            int stageAttempt,
            FileParseStageReceiptStatus status,
            long createdAtSeconds,
            Integer completedAtSeconds
    ) {
        FileParseStageReceiptSnapshot receipt = mock(FileParseStageReceiptSnapshot.class);
        when(receipt.stageCode()).thenReturn(stageCode);
        when(receipt.stageAttempt()).thenReturn(stageAttempt);
        when(receipt.jobAttempt()).thenReturn(1);
        when(receipt.status()).thenReturn(status);
        when(receipt.createdAt()).thenReturn(CREATED_AT.plusSeconds(createdAtSeconds));
        when(receipt.completedAt()).thenReturn(
                completedAtSeconds == null ? null : CREATED_AT.plusSeconds(completedAtSeconds)
        );
        return receipt;
    }
}
