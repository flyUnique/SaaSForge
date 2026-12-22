package io.saasforge.ocr.port;

import io.saasforge.ocr.domain.OcrRecognition;

import java.util.Optional;

public interface OcrRecognitionRepository {
    /** Serializes acceptance for one tenant/App/key until the surrounding transaction completes. */
    void lockSubmission(Long tenantId, Long sourceAppId, String idempotencyKey);

    void save(OcrRecognition recognition);
    Optional<OcrRecognition> findById(Long tenantId, Long sourceAppId, Long recognitionId);
    Optional<OcrRecognition> findByIdempotencyKey(Long tenantId, Long sourceAppId, String idempotencyKey);
    Optional<OcrRecognition> findByAsyncJobId(Long tenantId, Long sourceAppId, Long asyncJobId);

}
