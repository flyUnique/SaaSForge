package io.saasforge.ocr.application;

import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record SubmitOcrRecognitionCommand(SecurityContext context, String fileCode, OcrRecognitionType recognitionType,
        String idempotencyKey, String providerCode, OcrUrlInput urlInput, OcrProfileSelection executionProfile) {
    public SubmitOcrRecognitionCommand(SecurityContext context, String fileCode, OcrRecognitionType recognitionType,
            String idempotencyKey, String providerCode) {
        this(context, fileCode, recognitionType, idempotencyKey, providerCode, null);
    }

    public SubmitOcrRecognitionCommand(SecurityContext context, String fileCode, OcrRecognitionType recognitionType,
            String idempotencyKey) {
        this(context, fileCode, recognitionType, idempotencyKey, null);
    }

    public SubmitOcrRecognitionCommand(SecurityContext context, String fileCode, OcrRecognitionType recognitionType,
            String idempotencyKey, String providerCode, OcrUrlInput urlInput) {
        this(context, fileCode, recognitionType, idempotencyKey, providerCode, urlInput, null);
    }

    public SubmitOcrRecognitionCommand {
        Objects.requireNonNull(context, "context must not be null");
        if (urlInput == null ? fileCode == null || fileCode.isBlank() : fileCode != null) {
            throw new IllegalArgumentException("OCR requires exactly one file reference or URL source");
        }
        Objects.requireNonNull(recognitionType, "recognitionType must not be null");
        if (providerCode != null) providerCode = OcrProviderRegistry.canonicalCode(providerCode);
    }

    public static SubmitOcrRecognitionCommand fromUrl(SecurityContext context, OcrUrlInput input,
            OcrRecognitionType type, String idempotencyKey, String providerCode) {
        return new SubmitOcrRecognitionCommand(context, null, type, idempotencyKey, providerCode,
                Objects.requireNonNull(input, "URL input must not be null"));
    }
    public static SubmitOcrRecognitionCommand fromUrl(SecurityContext context, OcrUrlInput input,
            OcrRecognitionType type, String idempotencyKey, String providerCode, OcrProfileSelection executionProfile) {
        return new SubmitOcrRecognitionCommand(context, null, type, idempotencyKey, providerCode,
                Objects.requireNonNull(input, "URL input must not be null"), executionProfile);
    }

}
