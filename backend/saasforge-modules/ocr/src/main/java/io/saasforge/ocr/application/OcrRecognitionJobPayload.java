package io.saasforge.ocr.application;

import io.saasforge.common.json.LongValueContract;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileProcessingSource;
import io.saasforge.ocr.domain.OcrRecognitionType;

import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;

/** Exact recognition and accepted source identity; URL credentials never enter the task payload. */
public record OcrRecognitionJobPayload(Long recognitionId, String fileCode, OcrRecognitionType recognitionType,
        Long sourceBindingId, ExpectedFileBinding sourceBinding, String providerCode, String sourceDigest, String executionProfileDigest) {
    public static final Set<String> ALLOWED_CONTENT_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final Set<String> URL_KEYS = Set.of("recognitionId", "recognitionType", "providerCode", "sourceType", "sourceDigest", "executionProfileDigest");

    public OcrRecognitionJobPayload(Long recognitionId, String fileCode, OcrRecognitionType recognitionType,
            Long sourceBindingId, ExpectedFileBinding sourceBinding, String providerCode) {
        this(recognitionId, fileCode, recognitionType, sourceBindingId, sourceBinding, providerCode, null);
    }

    public OcrRecognitionJobPayload(Long recognitionId, String fileCode, OcrRecognitionType recognitionType,
            Long sourceBindingId, ExpectedFileBinding sourceBinding, String providerCode, String sourceDigest) {
        this(recognitionId, fileCode, recognitionType, sourceBindingId, sourceBinding, providerCode, sourceDigest, null);
    }

    public OcrRecognitionJobPayload withExecutionProfileDigest(String digest) {
        return new OcrRecognitionJobPayload(recognitionId, fileCode, recognitionType, sourceBindingId, sourceBinding,
                providerCode, sourceDigest, digest);
    }

    public OcrRecognitionJobPayload {
        if (recognitionId == null || recognitionId <= 0 || recognitionType == null) {
            throw new IllegalArgumentException("OCR task requires a positive recognition and type");
        }
        if (sourceDigest != null) {
            if (!sourceDigest.matches("[0-9a-f]{64}") || fileCode != null || sourceBindingId != null || sourceBinding != null
                    || providerCode == null) {
                throw new IllegalArgumentException("OCR URL task source is invalid");
            }
        } else if (fileCode == null || fileCode.isBlank() || sourceBindingId == null || sourceBindingId <= 0 || sourceBinding == null) {
            throw new IllegalArgumentException("OCR file task source is invalid");
        }
        if (executionProfileDigest != null && !executionProfileDigest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("OCR profile digest is invalid");
        if (providerCode != null) providerCode = OcrProviderRegistry.canonicalCode(providerCode);
    }

    public static OcrRecognitionJobPayload accepted(Long recognitionId, String fileCode, OcrRecognitionType type,
            FileProcessingSource source, String providerCode) {
        return new OcrRecognitionJobPayload(recognitionId, fileCode, type, source.bindingId(), source.binding(), providerCode);
    }

    public static OcrRecognitionJobPayload acceptedUrl(Long recognitionId, OcrRecognitionType type,
            String sourceDigest, String providerCode) {
        return new OcrRecognitionJobPayload(recognitionId, null, type, null, null, providerCode, sourceDigest);
    }

    public boolean urlSource() { return sourceDigest != null; }

    public static OcrRecognitionJobPayload from(Map<String, Object> payload) {
        String sourceType = payload.containsKey("sourceType") ? text(payload, "sourceType") : "FILE";
        Long id = LongValueContract.positiveString(payload.get("recognitionId"), "recognitionId");
        var type = OcrRecognitionType.valueOf(text(payload, "recognitionType"));
        if ("URL".equals(sourceType)) {
            if (!URL_KEYS.containsAll(payload.keySet())) throw new IllegalArgumentException("OCR URL task has unexpected source fields");
            return acceptedUrl(id, type, text(payload, "sourceDigest"), text(payload, "providerCode"))
                    .withExecutionProfileDigest(payload.containsKey("executionProfileDigest") ? text(payload, "executionProfileDigest") : null);
        }
        if (!"FILE".equals(sourceType) || payload.containsKey("sourceDigest") || payload.containsKey("sourceUrl")
                || payload.containsKey("fileUrl") || payload.containsKey("url")) {
            throw new IllegalArgumentException("OCR task source type is invalid");
        }
        return new OcrRecognitionJobPayload(id, text(payload, "fileCode"), type,
                LongValueContract.positiveString(payload.get("sourceBindingId"), "sourceBindingId"),
                new ExpectedFileBinding(text(payload, "sourceBizType"), text(payload, "sourceBizId"), text(payload, "sourceBizRole")),
                payload.containsKey("providerCode") ? text(payload, "providerCode") : null)
                .withExecutionProfileDigest(payload.containsKey("executionProfileDigest") ? text(payload, "executionProfileDigest") : null);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("recognitionId", recognitionId.toString());
        payload.put("recognitionType", recognitionType.name());
        if (urlSource()) {
            payload.put("sourceType", "URL");
            payload.put("sourceDigest", sourceDigest);
        } else {
            payload.put("fileCode", fileCode);
            payload.put("sourceBindingId", sourceBindingId.toString());
            payload.put("sourceBizType", sourceBinding.bizType());
            payload.put("sourceBizId", sourceBinding.bizId());
            payload.put("sourceBizRole", sourceBinding.bizRole());
        }
        if (providerCode != null) payload.put("providerCode", providerCode);
        if (executionProfileDigest != null) payload.put("executionProfileDigest", executionProfileDigest);
        return Map.copyOf(payload);
    }

    private static String text(Map<String, Object> payload, String key) {
        if (!(payload.get(key) instanceof String value) || value.isBlank()) {
            throw new IllegalArgumentException(key + " must explicitly be a nonblank string");
        }
        return value;
    }
}
