package io.saasforge.ocr.application;

import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.domain.OcrExecutionProfile;

import io.saasforge.common.http.ProviderHttpCredentials;

import java.net.URI;

public record SynchronousOcrCommand(
        OcrRecognitionType recognitionType,
        URI fileUrl,
        String filename,
        String contentType,
        Integer imageWidth,
        Integer imageHeight,
        String providerCode,
        OcrExecutionProfile executionProfile,
        ProviderHttpCredentials.Attempt attempt
) {
    public SynchronousOcrCommand(OcrRecognitionType recognitionType, URI fileUrl, String filename, String contentType,
            Integer imageWidth, Integer imageHeight, String providerCode, OcrExecutionProfile executionProfile) {
        this(recognitionType, fileUrl, filename, contentType, imageWidth, imageHeight, providerCode, executionProfile, null);
    }

    public SynchronousOcrCommand withAttempt(ProviderHttpCredentials.Attempt proof) {
        return new SynchronousOcrCommand(recognitionType, fileUrl, filename, contentType, imageWidth, imageHeight,
                providerCode, executionProfile, proof);
    }

    public SynchronousOcrCommand(OcrRecognitionType recognitionType, URI fileUrl, String filename, String contentType) {
        this(recognitionType, fileUrl, filename, contentType, null, null, null);
    }

    public SynchronousOcrCommand(OcrRecognitionType recognitionType, URI fileUrl, String filename, String contentType,
                                 Integer imageWidth, Integer imageHeight) {
        this(recognitionType, fileUrl, filename, contentType, imageWidth, imageHeight, null);
    }

    public SynchronousOcrCommand(OcrRecognitionType recognitionType, URI fileUrl, String filename, String contentType,
                                 String providerCode) {
        this(recognitionType, fileUrl, filename, contentType, null, null, providerCode);
    }

    public SynchronousOcrCommand(OcrRecognitionType recognitionType, URI fileUrl, String filename, String contentType,
            Integer imageWidth, Integer imageHeight, String providerCode) {
        this(recognitionType, fileUrl, filename, contentType, imageWidth, imageHeight, providerCode, null);
    }

    public SynchronousOcrCommand {
        if ((imageWidth == null) != (imageHeight == null)
                || (imageWidth != null && (imageWidth < 1 || imageHeight < 1))) {
            throw new IllegalArgumentException("OCR image dimensions must be positive and complete");
        }
    }

    @Override
    public String toString() {
        return "SynchronousOcrCommand[recognitionType=" + recognitionType + ", source=<redacted>]";
    }
}
