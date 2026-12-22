package io.saasforge.fileparsing.port;

import java.util.Optional;

public interface FileParseReviewRepository {

    void save(FileParseReviewSnapshot review);

    Optional<FileParseReviewSnapshot> findByCandidateItemId(
            Long tenantId,
            Long sourceAppId,
            Long requestId,
            Long candidateItemId
    );
}
