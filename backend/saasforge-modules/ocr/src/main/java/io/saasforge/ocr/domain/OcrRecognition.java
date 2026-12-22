package io.saasforge.ocr.domain;

import java.time.Instant;

public record OcrRecognition(
        Long id, Long tenantId, Long sourceAppId, Long asyncJobId, String fileCode, OcrRecognitionType recognitionType,
        String providerCode, String idempotencyKey, String resultPayload,
        String resultSummaryPayload, String providerRequestId, String providerErrorCode,
        Instant createdAt, Instant completedAt, Instant updatedAt, Long versionNo, OcrUrlSourceSnapshot urlSource, String executionProfilePayload
) {
    public OcrRecognition(Long id, Long tenantId, Long sourceAppId, Long asyncJobId, String fileCode,
            OcrRecognitionType recognitionType, String providerCode, String idempotencyKey, String resultPayload,
            String resultSummaryPayload, String providerRequestId, String providerErrorCode,
            Instant createdAt, Instant completedAt, Instant updatedAt, Long versionNo) {
        this(id, tenantId, sourceAppId, asyncJobId, fileCode, recognitionType, providerCode, idempotencyKey,
                resultPayload, resultSummaryPayload, providerRequestId, providerErrorCode,
                createdAt, completedAt, updatedAt, versionNo, null);
    }

    public OcrRecognition(Long id, Long tenantId, Long sourceAppId, Long asyncJobId, String fileCode,
            OcrRecognitionType recognitionType, String providerCode, String idempotencyKey, String resultPayload,
            String resultSummaryPayload, String providerRequestId, String providerErrorCode,
            Instant createdAt, Instant completedAt, Instant updatedAt, Long versionNo, OcrUrlSourceSnapshot urlSource) {
        this(id, tenantId, sourceAppId, asyncJobId, fileCode, recognitionType, providerCode, idempotencyKey,
                resultPayload, resultSummaryPayload, providerRequestId, providerErrorCode,
                createdAt, completedAt, updatedAt, versionNo, urlSource, null);
    }

    public OcrRecognition {
        if (id == null || id <= 0 || tenantId == null || tenantId <= 0 || sourceAppId == null || sourceAppId <= 0) {
            throw new IllegalArgumentException("OCR identity, tenant and source App must be positive");
        }
        if (urlSource == null && (fileCode == null || fileCode.isBlank()) || urlSource != null && fileCode != null) {
            throw new IllegalArgumentException("OCR requires exactly one file or URL source");
        }
    }

    public String sourceType() {
        return urlSource == null ? "FILE" : "URL";
    }

    public OcrRecognition withAsyncJobId(Long jobId, Instant now) {
        return new OcrRecognition(id, tenantId, sourceAppId, jobId, fileCode, recognitionType, providerCode, idempotencyKey,
                resultPayload, resultSummaryPayload, providerRequestId, providerErrorCode,
                createdAt, completedAt, now, versionNo, urlSource, executionProfilePayload);
    }

    public OcrRecognition completed(String provider, String payload, String summary, String requestId, Instant now) {
        if (providerCode != null && !providerCode.equals(provider)) {
            throw new IllegalArgumentException("OCR provider does not match its recognition");
        }
        return new OcrRecognition(id, tenantId, sourceAppId, asyncJobId, fileCode, recognitionType, provider, idempotencyKey,
                payload, summary, requestId, null, createdAt, now, now, versionNo, urlSource, executionProfilePayload);
    }

    public OcrRecognition withProviderCode(String provider, Instant now) {
        if (provider == null || provider.isBlank() || (providerCode != null && !providerCode.equals(provider))) {
            throw new IllegalArgumentException("OCR provider does not match its recognition");
        }
        return new OcrRecognition(id, tenantId, sourceAppId, asyncJobId, fileCode, recognitionType, provider, idempotencyKey,
                resultPayload, resultSummaryPayload, providerRequestId, providerErrorCode, createdAt, completedAt, now, versionNo,
                urlSource, executionProfilePayload);
    }
}
