package io.saasforge.fileparsing.application.query;

import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import java.time.Instant;

/** Bounded polling projection; excludes candidates, artifacts and stage history. */
public record FileParseRequestStatusView(
        Long requestId, FileParseRequestStatus status, FileParseStageCode currentStageCode,
        boolean detailStatusRevealed, Long asyncJobId, Instant createdAt,
        Instant candidateReadyAt, Instant terminalAt, long versionNo, String errorMessage
) {
    static FileParseRequestStatusView from(FileParseRequestSnapshot request, String errorMessage) {
        return new FileParseRequestStatusView(request.requestId(), request.status(), request.currentStageCode(),
                request.detailStatusRevealed(), request.asyncJobId(), request.createdAt(),
                request.candidateReadyAt(), request.terminalAt(), request.versionNo(), errorMessage);
    }
}
