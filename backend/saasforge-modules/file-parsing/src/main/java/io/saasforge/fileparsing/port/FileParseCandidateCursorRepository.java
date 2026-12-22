package io.saasforge.fileparsing.port;

import java.time.Instant;
import java.util.List;

public interface FileParseCandidateCursorRepository {

    List<FileParseCandidateCursorEntry> findReadyAfter(
            Long tenantId,
            Long sourceAppId,
            String profileCode,
            String bizType,
            String bizId,
            FileParseCandidateSummaryPredicate summaryPredicate,
            Instant afterCreatedAt,
            Long afterCandidateItemId,
            int limit
    );
}
