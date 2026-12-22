package io.saasforge.ocr.port;

import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrExecutionProfile;
import io.saasforge.ocr.domain.OcrRecognitionType;

import io.saasforge.common.http.ProviderHttpCredentials;

import java.net.URI;
import java.util.Optional;

public interface OcrProvider {

    String providerCode();

    /** Custom providers qualify native execution only when they supply an exact server-owned SDK/configuration binding. */
    default java.util.Optional<OcrNativeProviderBinding> nativeBinding() {return java.util.Optional.empty();}

    default boolean requiresHttpCredentialProof() { return false; }

    default boolean requiresManagedCredentialProof() { return requiresHttpCredentialProof(); }

    default void pinAcceptedNativeJob(OcrNativeCredentials.AcceptedJob job) { }

    default Optional<OcrProviderResult> recoverNative(ProviderHttpCredentials.Attempt owner,
            OcrRecognitionType type, OcrExecutionProfile profile) { return Optional.empty(); }

    default void publishAcceptedNativeJob(ProviderHttpCredentials.Attempt owner, OcrRecognitionType type,
            OcrExecutionProfile profile, Runnable publish) { publish.run(); }

    default void settleNativeArtifact(ProviderHttpCredentials.Attempt owner, OcrRecognitionType type,
            OcrExecutionProfile profile, Long artifactId) { }

    OcrProviderResult recognize(OcrProviderRequest request);

    record OcrProviderRequest(OcrRecognitionType recognitionType, URI fileUrl, String filename, String contentType,
            Integer imageWidth, Integer imageHeight, OcrExecutionProfile executionProfile, ProviderHttpCredentials.Attempt attempt) {
        public OcrProviderRequest(OcrRecognitionType recognitionType, URI fileUrl, String filename, String contentType,
                Integer imageWidth, Integer imageHeight, OcrExecutionProfile executionProfile) {
            this(recognitionType, fileUrl, filename, contentType, imageWidth, imageHeight, executionProfile, null);
        }
        public OcrProviderRequest(OcrRecognitionType recognitionType, URI fileUrl, String filename, String contentType) {
            this(recognitionType, fileUrl, filename, contentType, null, null);
        }
        public OcrProviderRequest(OcrRecognitionType recognitionType, URI fileUrl, String filename, String contentType,
                Integer imageWidth, Integer imageHeight) {
            this(recognitionType, fileUrl, filename, contentType, imageWidth, imageHeight, null);
        }
        public OcrProviderRequest {
            if ((imageWidth == null) != (imageHeight == null)
                    || (imageWidth != null && (imageWidth < 1 || imageHeight < 1))) {
                throw new IllegalArgumentException("OCR image dimensions must be positive and complete");
            }
        }
    }
}
